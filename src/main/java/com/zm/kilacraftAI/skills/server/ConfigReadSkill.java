package com.zm.kilacraftAI.skills.server;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.enums.PluginPermissionEnum;
import com.zm.kilacraftAI.compat.folia.FoliaCompat;
import com.zm.kilacraftAI.config.ConfigManager;
import com.zm.kilacraftAI.config.SkillConfigManager;
import com.zm.kilacraftAI.i18n.I18nService;
import com.zm.kilacraftAI.service.fileops.*;
import com.zm.kilacraftAI.skills.framework.*;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.permissions.Permission;
import org.bukkit.plugin.Plugin;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Collectors;

/**
 * 插件配置阅读技能（服主级运维，纯只读）
 *
 * <p>三个入口共享 plugins 目录沙箱：原文/结构化双视图读取、与 JAR 内置默认配置
 * 对照（脱敏 diff）、plugin.yml 元数据查询。compare_defaults 的对照 diff 走
 * {@code SkillResult.evidence} 证据通道（预算内供裁决/二次分析消费），message 只留
 * 对照结论与侧向说明；read 的配置项原文引用即应答交付物，留在 message。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-25
 */
public class ConfigReadSkill implements Skill {

    /**
     * 技能名（LLM 意图识别的身份标识）
     */
    public static final String SKILL_NAME = "config_read";

    /**
     * 对照/读取的文件字节上限（超出引导先定位再窗口读）
     */
    private static final long MAX_FILE_BYTES = 512L * 1024L;
    /**
     * JAR 扫描上限（plugins 目录文件数封顶）
     */
    private static final int MAX_JARS = 300;
    private static final Set<String> VALID_VIEWS = Set.of("raw", "structure");

    private final SkillConfigManager configManager;

    public ConfigReadSkill() {
        SkillConfigManager cm = SkillConfigManager.getInstance();
        this.configManager = cm;
        if (cm != null && cm.getSkillConfig(this) == null) {
            cm.saveDefaultSkillConfig(this);
            cm.loadSingleSkillConfig(this);
        }
    }

    private SkillConfig getConfig() {
        return configManager != null ? configManager.getSkillConfig(this) : null;
    }

    @Override
    public String getName() {
        return SKILL_NAME;
    }

    @Override
    public String getRequiredPermission() {
        return PluginPermissionEnum.SERVER_FILE_READ.getNode();
    }

    @Override
    public boolean isAvailable(SkillContext context) {
        ConfigManager cm = KilacraftAI.getInstance() != null ? KilacraftAI.getInstance().getConfigManager() : null;
        return cm == null || cm.isServerOpsEnabled();
    }

    @Override
    public String getDescription() {
        SkillConfig config = getConfig();
        return (config != null && !config.getDescription().isEmpty()) ? config.getDescription() : null;
    }

    @Override
    public Map<String, String> getActions() {
        SkillConfig config = getConfig();
        return (config != null && config.getActionDescriptions() != null) ? new LinkedHashMap<>(config.getActionDescriptions()) : Collections.emptyMap();
    }

    @Override
    public List<String> getHints() {
        SkillConfig config = getConfig();
        return (config != null && config.getHints() != null) ? new ArrayList<>(config.getHints()) : Collections.emptyList();
    }

    @Override
    public CompletableFuture<SkillResult> execute(SkillContext context) {
        Player player = context.getPlayer();
        if (player == null) {
            return completedFailure(I18nService.tr("此功能仅限玩家使用"));
        }
        if (!player.hasPermission(getRequiredPermission())) {
            return completedFailure(I18nService.tr("你没有权限使用此功能: {}", getRequiredPermission()));
        }
        String action = context.getAction();
        return switch (action == null ? "" : action) {
            case "read" -> doRead(context);
            case "compare_defaults" -> doCompareDefaults(context);
            case "plugin_meta" -> doPluginMeta(context);
            default -> completedFailure(I18nService.tr("未知动作: {}", action));
        };
    }

    record Components(SandboxedFileAccess sandbox, SensitiveItemProtector protector, long maxReadBytes,
                      int maxReadLines) {
    }

    private record PluginMeta(String name, String version, String main, String apiVersion, List<String> authors,
                              String website, String description, List<String> depend, List<String> softDepend,
                              List<Map<String, Object>> commands, List<String> permissions, boolean loaded) {
    }

    Components componentsConfig() {
        KilacraftAI plugin = KilacraftAI.getInstance();
        ConfigManager cm = plugin != null ? plugin.getConfigManager() : null;
        List<String> dirs = cm != null ? cm.getServerOpsAllowedDirs() : List.of("plugins", "logs", "crash-reports");
        Path dataFolder = plugin != null ? plugin.getDataFolder().toPath() : Path.of("plugins/Kilacraft-AI");
        Path serverRoot = FileOpsSkill.resolveServerRoot(plugin, dataFolder);
        SensitiveItemProtector protector = new SensitiveItemProtector(cm != null ? cm.getServerOpsSensitiveKeys() : SensitiveItemProtector.DEFAULT_SENSITIVE_KEYS);
        return new Components(new SandboxedFileAccess(serverRoot, dirs), protector, cm != null ? cm.getServerOpsMaxReadBytes() : 256 * 1024L, cm != null ? cm.getServerOpsMaxReadLines() : 1000);
    }

    private CompletableFuture<SkillResult> doRead(SkillContext context) {
        String pluginName = SkillEntityHelper.getString(context, "plugin");
        if (pluginName == null) {
            return completedFailure(missingParam("plugin", I18nService.tr("插件名")));
        }
        String file = SkillEntityHelper.getString(context, "file", "config.yml");
        String view = SkillEntityHelper.getString(context, "view", "raw");
        int offset = SkillEntityHelper.getIntClamped(context, "offset", 1, 1, Integer.MAX_VALUE);
        int limit = SkillEntityHelper.getIntClamped(context, "limit", 80, 10, 200);
        if (!VALID_VIEWS.contains(view)) {
            return completedFailure(I18nService.tr("无效的视图类型: {}（取值 raw/structure）", view));
        }
        if (isUnsafeName(pluginName) || file.contains("..")) {
            return completedFailure(I18nService.tr("插件名或文件路径不支持路径上跳: {}", pluginName + "/" + file));
        }
        return CompletableFuture.supplyAsync(() -> {
            Components c = componentsConfig();
            try {
                Path dir = resolvePluginDir(c, pluginName);
                if (dir == null) {
                    return SkillResult.failure(I18nService.tr("未找到插件数据目录: {}（插件可能尚未生成配置文件，或名称有误）", pluginName));
                }
                String relative = "plugins/" + dir.getFileName() + "/" + file;
                Path target = c.sandbox().resolveRead(relative);
                if (!Files.isRegularFile(target)) {
                    return SkillResult.failure(I18nService.tr("配置文件不存在: {}", relative));
                }
                if ("structure".equals(view)) {
                    return readStructured(c, pluginName, dir, file, target, offset, limit);
                }
                FileWindowReader.ReadResult r = FileWindowReader.read(target, offset, limit, c.maxReadBytes(), c.maxReadLines(), c.protector());
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("plugin", pluginName);
                data.put("dir", dir.getFileName().toString());
                data.put("file", file);
                data.put("view", "raw");
                data.put("total_lines", r.totalLines());
                data.put("start_line", r.startLine());
                data.put("end_line", r.endLine());
                data.put("truncated", r.truncated());
                String message = I18nService.tr("插件 {} 的 {}（第 {}-{} 行，共 {} 行）：\n{}", pluginName, relative, r.startLine(), r.endLine(), r.totalLines(), r.numberedText());
                return SkillResult.success(message, data);
            } catch (FileOpsException e) {
                return SkillResult.failure(e.getMessage());
            } catch (IOException e) {
                return SkillResult.failure(I18nService.tr("读取配置失败: {}", e.getMessage()));
            }
        }, FoliaCompat.getIOPool());
    }

    private SkillResult readStructured(Components c, String pluginName, Path dir, String file, Path target, int offset, int limit) throws IOException {
        if (Files.size(target) > MAX_FILE_BYTES) {
            return SkillResult.failure(I18nService.tr("配置文件过大（{} 字节），structure 视图不可用——改用 raw 视图按窗口读取", Files.size(target)));
        }
        List<String> lines;
        try {
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.loadFromString(Files.readString(target, StandardCharsets.UTF_8));
            lines = flattenConfig(yaml, c.protector());
        } catch (Exception e) {
            return SkillResult.failure(I18nService.tr("配置解析失败（structure 视图）: {}（可改用 raw 视图查看原文）", e.getMessage()));
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("plugin", pluginName);
        data.put("dir", dir.getFileName().toString());
        data.put("file", file);
        data.put("view", "structure");
        data.put("keys_total", lines.size());
        if (lines.isEmpty()) {
            return SkillResult.success(I18nService.tr("插件 {} 的 {} 无可解析的键值（空文件或全部为注释）", pluginName, file), data);
        }
        int start = Math.min(offset, lines.size());
        int end = Math.min(lines.size(), start + limit - 1);
        data.put("start_index", start);
        data.put("end_index", end);
        data.put("truncated", end < lines.size());
        String slice = String.join("\n", lines.subList(start - 1, end));
        String message = I18nService.tr("插件 {} 的 {} 配置结构（共 {} 个键，第 {}-{} 项）：\n{}", pluginName, file, lines.size(), start, end, slice);
        return SkillResult.success(message, data);
    }

    /**
     * YAML 扁平化为 {@code path.to.key: value} 行——叶子键全展开，值截断、列表折叠，
     * 整行经敏感项掩码（掩码按键名命中，路径本身即键名）。
     */
    private List<String> flattenConfig(YamlConfiguration yaml, SensitiveItemProtector protector) {
        List<String> lines = new ArrayList<>();
        for (String key : yaml.getKeys(true)) {
            if (yaml.isConfigurationSection(key)) {
                continue;
            }
            lines.add(protector.mask(key + ": " + renderValue(yaml.get(key))));
        }
        return lines;
    }

    private static String renderValue(Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof List<?> list) {
            List<String> items = list.stream().map(String::valueOf).collect(Collectors.toList());
            List<String> shown = items.size() > 10 ? items.subList(0, 10) : items;
            return "[" + String.join(", ", shown) + (items.size() > 10 ? ", ..." : "") + "]";
        }
        String s = String.valueOf(value);
        return s.length() > 120 ? s.substring(0, 120) + "..." : s;
    }

    private CompletableFuture<SkillResult> doCompareDefaults(SkillContext context) {
        String pluginName = SkillEntityHelper.getString(context, "plugin");
        if (pluginName == null) {
            return completedFailure(missingParam("plugin", I18nService.tr("插件名")));
        }
        String file = SkillEntityHelper.getString(context, "file", "config.yml");
        if (isUnsafeName(pluginName) || file.contains("..")) {
            return completedFailure(I18nService.tr("插件名或文件路径不支持路径上跳: {}", pluginName + "/" + file));
        }
        return CompletableFuture.supplyAsync(() -> {
            Components c = componentsConfig();
            try {
                Path dir = resolvePluginDir(c, pluginName);
                if (dir == null) {
                    return SkillResult.failure(I18nService.tr("未找到插件数据目录: {}（插件可能尚未生成配置文件，或名称有误）", pluginName));
                }
                String relative = "plugins/" + dir.getFileName() + "/" + file;
                Path diskFile = c.sandbox().resolveRead(relative);
                if (!Files.isRegularFile(diskFile)) {
                    return SkillResult.failure(I18nService.tr("配置文件不存在: {}", relative));
                }
                if (Files.size(diskFile) > MAX_FILE_BYTES) {
                    return SkillResult.failure(I18nService.tr("配置文件过大（{} 字节），无法对照", Files.size(diskFile)));
                }
                Path jar = locatePluginJar(c, pluginName);
                if (jar == null) {
                    return SkillResult.failure(I18nService.tr("未找到插件 JAR: {}", pluginName));
                }
                String jarText = readJarEntryText(jar, file, (int) MAX_FILE_BYTES);
                if (jarText == null) {
                    return SkillResult.failure(I18nService.tr("JAR 内无默认配置: {}（该插件可能不打包默认配置文件）", file));
                }
                String diskText = Files.readString(diskFile, StandardCharsets.UTF_8);
                // 换行统一后 diff，避免 CRLF/LF 差异把每一行都标成变更
                String maskedJar = c.protector().mask(jarText.replace("\r\n", "\n"));
                String maskedDisk = c.protector().mask(diskText.replace("\r\n", "\n"));
                FileDiffCalculator.RenderedDiff diff = FileDiffCalculator.renderText(maskedJar, maskedDisk, 2, 80);
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("plugin", pluginName);
                data.put("file", file);
                data.put("identical", diff.text().isBlank());
                data.put("truncated", diff.truncated());
                if (diff.text().isBlank()) {
                    return SkillResult.success(I18nService.tr("插件 {} 的 {} 与 JAR 默认配置一致（无差异）", pluginName, file), data);
                }
                String message = I18nService.tr("插件 {} 的 {} 与 JAR 默认配置存在差异（已脱敏；- 为 JAR 默认独有，+ 为当前配置独有）", pluginName, file);
                return SkillResult.success(message, data).withEvidence(diff.text());
            } catch (FileOpsException e) {
                return SkillResult.failure(e.getMessage());
            } catch (IOException e) {
                return SkillResult.failure(I18nService.tr("读取配置失败: {}", e.getMessage()));
            }
        }, FoliaCompat.getIOPool());
    }

    private CompletableFuture<SkillResult> doPluginMeta(SkillContext context) {
        String pluginName = SkillEntityHelper.getString(context, "plugin");
        if (pluginName == null) {
            return completedFailure(missingParam("plugin", I18nService.tr("插件名")));
        }
        // locatePluginJar 直接拼 plugins/<name>.jar，路径分隔符/上跳会越出沙箱白名单读任意 JAR
        if (isUnsafeName(pluginName)) {
            return completedFailure(I18nService.tr("插件名不支持路径分隔符: {}", pluginName));
        }
        return CompletableFuture.supplyAsync(() -> {
            Components c = componentsConfig();
            try {
                PluginMeta meta = resolvePluginMeta(c, pluginName);
                if (meta == null) {
                    return SkillResult.failure(I18nService.tr("未找到插件: {}（既未加载也无匹配 JAR）", pluginName));
                }
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("name", meta.name());
                data.put("version", meta.version());
                data.put("main", meta.main());
                data.put("api_version", meta.apiVersion());
                data.put("authors", meta.authors());
                data.put("website", meta.website());
                data.put("description", meta.description());
                data.put("depend", meta.depend());
                data.put("softdepend", meta.softDepend());
                data.put("commands", meta.commands());
                data.put("permissions", meta.permissions());
                data.put("loaded", meta.loaded());

                String unknown = I18nService.tr("（无）");
                StringBuilder m = new StringBuilder();
                m.append(I18nService.tr("插件：{}", meta.name())).append('\n');
                m.append(I18nService.tr("版本：{}", meta.version() != null ? meta.version() : unknown)).append('\n');
                if (meta.main() != null) {
                    m.append(I18nService.tr("主类：{}", meta.main())).append('\n');
                }
                if (meta.apiVersion() != null) {
                    m.append(I18nService.tr("API 版本：{}", meta.apiVersion())).append('\n');
                }
                if (!meta.authors().isEmpty()) {
                    m.append(I18nService.tr("作者：{}", String.join(I18nService.tr("、"), meta.authors()))).append('\n');
                }
                if (meta.website() != null) {
                    m.append(I18nService.tr("网站：{}", meta.website())).append('\n');
                }
                if (meta.description() != null) {
                    m.append(I18nService.tr("描述：{}", truncate(meta.description().replace('\n', ' '), 200))).append('\n');
                }
                if (!meta.depend().isEmpty()) {
                    m.append(I18nService.tr("依赖：{}", String.join(I18nService.tr("、"), meta.depend()))).append('\n');
                }
                if (!meta.softDepend().isEmpty()) {
                    m.append(I18nService.tr("软依赖：{}", String.join(I18nService.tr("、"), meta.softDepend()))).append('\n');
                }
                if (!meta.commands().isEmpty()) {
                    String names = meta.commands().stream().map(cmd -> String.valueOf(cmd.get("name"))).limit(15).collect(Collectors.joining(I18nService.tr("、")));
                    m.append(I18nService.tr("命令（{} 个）：{}", meta.commands().size(), names)).append('\n');
                }
                if (!meta.permissions().isEmpty()) {
                    String names = meta.permissions().stream().limit(15).collect(Collectors.joining(I18nService.tr("、")));
                    m.append(I18nService.tr("权限（{} 个）：{}", meta.permissions().size(), names)).append('\n');
                }
                if (!meta.loaded()) {
                    m.append(I18nService.tr("（插件未加载，信息来自 JAR）"));
                }
                return SkillResult.success(m.toString(), data);
            } catch (FileOpsException e) {
                return SkillResult.failure(e.getMessage());
            } catch (IOException e) {
                return SkillResult.failure(I18nService.tr("读取插件信息失败: {}", e.getMessage()));
            }
        }, FoliaCompat.getIOPool());
    }

    /**
     * 插件元数据优先取已加载实例（最准确），未加载时回退 JAR 内 plugin.yml
     */
    private PluginMeta resolvePluginMeta(Components c, String pluginName) throws IOException {
        Plugin loaded;
        try {
            KilacraftAI plugin = KilacraftAI.getInstance();
            // 插件装卸窗口内列表拷贝非线程安全，读走主线程同步（对齐 ServerHealthGuardian 纪律）
            loaded = plugin != null ? FoliaCompat.callSync(plugin, () -> lookupLoadedPlugin(pluginName), 5) : lookupLoadedPlugin(pluginName);
        } catch (RuntimeException e) {
            loaded = null;
        }
        if (loaded != null) {
            var d = loaded.getDescription();
            List<Map<String, Object>> commands = new ArrayList<>();
            if (d.getCommands() != null) {
                d.getCommands().forEach((name, attrs) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("name", name);
                    Object desc = attrs.get("description");
                    m.put("description", desc != null ? String.valueOf(desc) : "");
                    commands.add(m);
                });
            }
            List<String> permissions = d.getPermissions() == null ? List.of() : d.getPermissions().stream().map(Permission::getName).collect(Collectors.toList());
            return new PluginMeta(d.getName(), d.getVersion(), d.getMain(), d.getAPIVersion(), d.getAuthors() == null ? List.of() : d.getAuthors(), d.getWebsite(), d.getDescription(), d.getDepend() == null ? List.of() : d.getDepend(), d.getSoftDepend() == null ? List.of() : d.getSoftDepend(), commands, permissions, true);
        }
        Path jar = locatePluginJar(c, pluginName);
        if (jar == null) {
            return null;
        }
        String yml = readJarEntryText(jar, "plugin.yml", 64 * 1024);
        if (yml == null) {
            return null;
        }
        try {
            YamlConfiguration yaml = new YamlConfiguration();
            // 权限/命令节点自带点（demo.use），默认 '.' 分隔符会把它拆成嵌套段——
            // 换成不会出现在 yml 键里的控制字符保住原始键名
            yaml.options().pathSeparator('\u0000');
            yaml.loadFromString(yml.replace("\r\n", "\n"));
            List<Map<String, Object>> commands = new ArrayList<>();
            ConfigurationSection cs = yaml.getConfigurationSection("commands");
            if (cs != null) {
                for (String key : cs.getKeys(false)) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("name", key);
                    ConfigurationSection cmd = cs.getConfigurationSection(key);
                    m.put("description", cmd != null ? cmd.getString("description", "") : "");
                    commands.add(m);
                }
            }
            List<String> permissions = new ArrayList<>();
            ConfigurationSection permSection = yaml.getConfigurationSection("permissions");
            if (permSection != null) {
                permissions.addAll(permSection.getKeys(false));
            }
            List<String> depend = yaml.getStringList("depend");
            List<String> softDepend = yaml.getStringList("softdepend");
            List<String> authors = yaml.getStringList("authors");
            String author = yaml.getString("author");
            if (authors.isEmpty() && author != null) {
                authors = List.of(author);
            }
            return new PluginMeta(yaml.getString("name", pluginName), yaml.getString("version"), yaml.getString("main"), yaml.getString("api-version"), authors, yaml.getString("website"), yaml.getString("description"), depend, softDepend, commands, permissions, false);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 已加载插件查找：精确名 → 大小写不敏感扫描（目录名与插件名常有大小写差异）
     */
    private static Plugin lookupLoadedPlugin(String pluginName) {
        Plugin exact = Bukkit.getPluginManager().getPlugin(pluginName);
        if (exact != null) {
            return exact;
        }
        for (Plugin p : Bukkit.getPluginManager().getPlugins()) {
            if (p.getName().equalsIgnoreCase(pluginName)) {
                return p;
            }
        }
        return null;
    }

    /**
     * 插件数据目录：先精确名，再大小写不敏感扫描（目录名与插件名常有大小写差异）
     */
    private Path resolvePluginDir(Components c, String pluginName) throws IOException {
        Path pluginsRoot = c.sandbox().resolveRead("plugins");
        if (!Files.isDirectory(pluginsRoot)) {
            return null;
        }
        Path direct = pluginsRoot.resolve(pluginName);
        if (Files.isDirectory(direct)) {
            return direct;
        }
        try (var stream = Files.list(pluginsRoot)) {
            for (Path p : stream.filter(Files::isDirectory).collect(Collectors.toList())) {
                if (p.getFileName().toString().equalsIgnoreCase(pluginName)) {
                    return p;
                }
            }
        }
        return null;
    }

    /**
     * 定位插件 JAR：先精确文件名，再文件名前缀，最后逐个读 JAR 内 plugin.yml 的
     * name 字段匹配（JAR 文件名与插件名不一致的兜底路径）。
     */
    private Path locatePluginJar(Components c, String pluginName) throws IOException {
        Path pluginsRoot = c.sandbox().resolveRead("plugins");
        Path exact = pluginsRoot.resolve(pluginName + ".jar");
        if (Files.isRegularFile(exact)) {
            return exact;
        }
        List<Path> jars;
        try (var stream = Files.list(pluginsRoot)) {
            jars = stream.filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar")).limit(MAX_JARS).collect(Collectors.toList());
        }
        for (Path jar : jars) {
            if (jar.getFileName().toString().regionMatches(true, 0, pluginName, 0, pluginName.length())) {
                return jar;
            }
        }
        for (Path jar : jars) {
            String name = readJarPluginName(jar);
            if (name != null && name.equalsIgnoreCase(pluginName)) {
                return jar;
            }
        }
        return null;
    }

    private String readJarPluginName(Path jar) {
        String yml;
        try {
            yml = readJarEntryText(jar, "plugin.yml", 64 * 1024);
        } catch (IOException e) {
            // 扫描语义：损坏的 JAR 跳过而非中断整个定位流程
            return null;
        }
        if (yml == null) {
            return null;
        }
        try {
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.loadFromString(yml.replace("\r\n", "\n"));
            return yaml.getString("name");
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 读 JAR 内文本条目（超上限截断；条目不存在返回 null，IO 失败抛出由调用方定语义）
     */
    private static String readJarEntryText(Path jar, String entryName, int maxChars) throws IOException {
        try (JarFile jf = new JarFile(jar.toFile())) {
            JarEntry entry = jf.getJarEntry(entryName);
            if (entry == null) {
                return null;
            }
            StringBuilder sb = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(jf.getInputStream(entry), StandardCharsets.UTF_8))) {
                char[] buf = new char[8192];
                int n;
                while ((n = reader.read(buf)) > 0) {
                    sb.append(buf, 0, n);
                    if (sb.length() > maxChars) {
                        break;
                    }
                }
            }
            return sb.length() > maxChars ? sb.substring(0, maxChars) : sb.toString();
        }
    }

    private static boolean isUnsafeName(String name) {
        return name.contains("/") || name.contains("\\") || name.contains("..");
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }

    private static String missingParam(String name, String desc) {
        return I18nService.tr("缺少参数: {}（{}）", name, desc);
    }

    private static CompletableFuture<SkillResult> completedFailure(String message) {
        return CompletableFuture.completedFuture(SkillResult.failure(message));
    }
}
