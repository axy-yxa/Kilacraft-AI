package com.zm.kilacraftAI.skills.server;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.enums.CacheCallTypeEnum;
import com.zm.kilacraftAI.common.enums.PluginPermissionEnum;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.common.util.SkillInternalCallSupport;
import com.zm.kilacraftAI.compat.folia.FoliaCompat;
import com.zm.kilacraftAI.config.ConfigArchiver;
import com.zm.kilacraftAI.config.ConfigManager;
import com.zm.kilacraftAI.config.SkillConfigManager;
import com.zm.kilacraftAI.db.model.FileRevisionEntry;
import com.zm.kilacraftAI.i18n.I18nService;
import com.zm.kilacraftAI.llm.LLMProvider;
import com.zm.kilacraftAI.service.fileops.*;
import com.zm.kilacraftAI.skills.framework.*;
import com.zm.kilacraftAI.skills.framework.resume.PendingResumeManager;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;

/**
 * 文件原语技能——服主级运维场景的底层文件操作（读/搜/列/行级编辑/整文件写/语义修改/版本恢复）。
 *
 * <p>路径安全唯一防线是 {@link SandboxedFileAccess} 五步校验链；写操作全链确认
 * （dryRun diff → NEED_INFO → 确认重放）；敏感项读侧掩码永不进入 LLM 视野。
 * apply_intent 复合 action 在内部运行有界定位-读取-创作-校验环（LLM 经
 * {@link SkillInternalCallSupport} 标准入口，治理口径统一）；每次成功写入经版本史回调
 * 登记 {@link FileRevisionEntry}（file_revert 的回滚数据底座）。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-18
 */
public class FileOpsSkill implements Skill, DynamicContextProvider {

    /**
     * 技能名（Mod 面板等消费方按名识别 file_ops 的消息脱敏，单一真源）
     */
    public static final String SKILL_NAME = "file_ops";
    private static final String LOG_PREFIX = "文件操作";

    /**
     * 内环定位规划 system 提示词（纯静态——缓存前缀保障）。仅大文件路径使用
     * （小文件整读直进创作，跳过本调用）；多候选关键词由循环逐个本地 grep，
     * 未命中不烧 LLM 轮次。
     */
    private static final String LOCATE_SYSTEM_PROMPT = """
            你是文件定位助手。根据用户的修改意图与目标信息，产出定位方案。仅输出纯 JSON，不输出任何其他内容：
            {"file":"文件路径","search_patterns":["候选关键词1","候选关键词2"]}
            规则：file 字段——目标已是具体文件时原样返回该路径；目标是目录时从列出的文件中选择与意图最相关的并返回其路径。search_patterns 字段——2 到 4 个候选搜索词，从修改意图中提炼（对象名、配置项名的可能写法、同义说法都可作为候选），按可能性从高到低排列；每个候选要短（单词或短语），不要用整句话。系统会按顺序逐个尝试。""";

    /**
     * 内环 patch 创作 system 提示词（纯静态——缓存前缀保障）。
     */
    private static final String PATCH_SYSTEM_PROMPT = """
            你是文件编辑助手。根据用户的修改意图与带行号的文件片段，产出精确的编辑指令。仅输出纯 JSON，不输出任何其他内容：
            {"old_text":"要替换的原文","new_text":"替换后的新文本"}
            规则：old_text 必须从片段中逐字符精确复制（含缩进与标点，不得凭记忆改写），可包含上下相邻行以保证在文件中唯一；new_text 是完成用户意图后的对应新内容，同样保持片段的缩进风格；两字段都不得为空；不得虚构片段中不存在的文本。""";

    /**
     * 创作窗口预算（行）——整文件不超过该窗口时跳过定位直读全文，与定位路径的窗口宽度一致。
     */
    private static final int AUTHOR_WINDOW_LINES = 110;

    private final SkillConfigManager configManager;

    /**
     * 待确认编辑暂存——apply_intent 确认重放时落盘玩家见过的那份预览；
     * TTL 对齐续体槽位配置（热重载友好，每写入现读）。
     */
    private final PendingEditStash pendingEditStash = new PendingEditStash(() -> {
        KilacraftAI plugin = KilacraftAI.getInstance();
        ConfigManager cm = plugin != null ? plugin.getConfigManager() : null;
        return cm != null ? cm.getPendingResumeTtlSeconds() : 300;
    });

    public FileOpsSkill() {
        SkillConfigManager cm = SkillConfigManager.getInstance();
        this.configManager = cm;
        // 编辑暂存与续体槽位同生命周期：续体被取消/清理/下线时同步清空对应暂存，
        // 防止旧 patch 被未来的确认请求误领
        PendingResumeManager.registerCleanupCallback((uuid, sid) -> this.pendingEditStash.clear(uuid, sid));
    }

    /**
     * file_ops 生命周期载荷（message / evidence）脱敏统一入口——trace 段、Mod 段推送等
     * StepEvent 消费方共用；非 file_ops 技能的载荷原样返回。插件实例未就绪（单测环境）
     * 时退默认敏感键集。
     */
    public static String sanitizeLifecyclePayload(String skillName, String payload) {
        if (payload == null || !SKILL_NAME.equals(skillName)) {
            return payload;
        }
        ConfigManager config = KilacraftAI.getInstance() != null ? KilacraftAI.getInstance().getConfigManager() : null;
        SensitiveItemProtector protector = config == null ? new SensitiveItemProtector() : new SensitiveItemProtector(config.getServerOpsSensitiveKeys());
        return FileOpsAuditSanitizer.sanitizeText(payload, protector);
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

    /**
     * Phase2 动态注入：当前配置的文件可访问目录——路径参数的合法前缀依据。
     */
    @Override
    public String getDynamicContext(Player player) {
        return I18nService.tr("【文件可访问目录】{}（文件路径以此为基准，白名单外不可访问）", String.join(I18nService.tr("、"), componentsConfig().allowedDirs()));
    }

    @Override
    public CompletableFuture<SkillResult> execute(SkillContext context) {
        Player player = context.getPlayer();
        if (player == null) {
            return CompletableFuture.completedFuture(SkillResult.failure(I18nService.tr("此功能仅限玩家使用")));
        }
        if (!player.hasPermission(getRequiredPermission())) {
            return CompletableFuture.completedFuture(SkillResult.failure(I18nService.tr("你没有权限使用此功能: {}", getRequiredPermission())));
        }
        String action = context.getAction();
        return switch (action == null ? "" : action) {
            case "file_read" -> doRead(context);
            case "file_search" -> doSearch(context);
            case "file_list" -> doList(context);
            case "file_edit" -> doEdit(context);
            case "file_write" -> doWrite(context);
            case "file_revert" -> doRevert(context);
            case "apply_intent" -> doApplyIntent(context);
            default -> CompletableFuture.completedFuture(SkillResult.failure(I18nService.tr("未知动作: {}", action)));
        };
    }

    record FileOpsComponents(SandboxedFileAccess sandbox, SensitiveItemProtector protector,
                             FilePatchExecutor patchExecutor, Path serverRoot, List<String> allowedDirs,
                             int maxReadLines, long maxReadBytes, int applyMaxRounds, int applyMaxCalls,
                             int applyCallTimeoutSeconds, FileRevisionStore revisions, Path backupRoot) {
    }

    /**
     * 文件原语禁止访问的数据目录内部路径：AI 文件编辑备份，以及含密钥的配置归档
     */
    static List<Path> protectedRoots(Path dataFolder) {
        return List.of(dataFolder.resolve("backups").toAbsolutePath().normalize(), dataFolder.resolve(ConfigArchiver.ROOT).toAbsolutePath().normalize());
    }

    /**
     * 每次执行按当前配置构建（配置热重载友好；组件本身是轻量对象）。无上下文时
     * 版本史回调不接线（读类 action 不产生写记录）。
     */
    FileOpsComponents componentsConfig() {
        return componentsConfig(null);
    }

    FileOpsComponents componentsConfig(@Nullable SkillContext ctx) {
        KilacraftAI plugin = KilacraftAI.getInstance();
        ConfigManager cm = plugin != null ? plugin.getConfigManager() : null;
        List<String> dirs = cm != null ? cm.getServerOpsAllowedDirs() : List.of("plugins", "logs");
        Path dataFolder = plugin != null ? plugin.getDataFolder().toPath() : Path.of("plugins/Kilacraft-AI");
        Path serverRoot = resolveServerRoot(plugin, dataFolder);
        Path backupRoot = dataFolder.resolve("backups").toAbsolutePath().normalize();
        SensitiveItemProtector protector = new SensitiveItemProtector(cm != null ? cm.getServerOpsSensitiveKeys() : SensitiveItemProtector.DEFAULT_SENSITIVE_KEYS);
        SandboxedFileAccess sandbox = new SandboxedFileAccess(serverRoot, dirs, protectedRoots(dataFolder));
        FileRevisionStore store = new DatabaseFileRevisionStore(plugin);
        // 版本史回调：executor 落盘成功后登记（补玩家/技能元数据后异步入库）
        java.util.function.Consumer<FilePatchExecutor.WrittenFileRecord> recorder = ctx == null ? null : r -> {
            Player p = ctx.getPlayer();
            if (p == null) {
                return;
            }
            store.record(new FileRevisionEntry(0, r.filePath(), "", p.getUniqueId().toString(), r.changeType(), r.oldBackupPath(), UUID.randomUUID().toString(), "FILE_OP", r.oldLines(), r.newLines(), r.diffSummary(), SKILL_NAME, ctx.getAction(), ctx.getRound(), System.currentTimeMillis()));
        };
        FilePatchExecutor executor = new FilePatchExecutor(sandbox, protector, backupRoot, serverRoot, recorder);
        return new FileOpsComponents(sandbox, protector, executor, serverRoot, dirs, cm != null ? cm.getServerOpsMaxReadLines() : 1000, cm != null ? cm.getServerOpsMaxReadBytes() : 256 * 1024L, cm != null ? cm.getServerOpsApplyMaxRounds() : 3, cm != null ? cm.getServerOpsApplyMaxCalls() : 5, cm != null ? cm.getServerOpsApplyCallTimeoutSeconds() : 45, store, backupRoot);
    }

    /**
     * 服务器根目录定位——file_ops 域内各 skill（file/log/config）共用的沙箱解析基准
     */
    static Path resolveServerRoot(KilacraftAI plugin, Path dataFolder) {
        if (plugin != null && plugin.getServer() != null && plugin.getServer().getWorldContainer() != null) {
            return plugin.getServer().getWorldContainer().toPath().toAbsolutePath().normalize();
        }
        Path absoluteData = dataFolder.toAbsolutePath().normalize();
        Path parent = absoluteData.getParent();
        if (parent != null && parent.getFileName() != null && "plugins".equalsIgnoreCase(parent.getFileName().toString())) {
            return parent.getParent() != null ? parent.getParent() : parent;
        }
        return parent != null ? parent : Path.of(".").toAbsolutePath().normalize();
    }

    /**
     * 当前 LLM Provider（每次取最新支持热切换；测试可覆写注入）。
     */
    LLMProvider resolveProvider() {
        KilacraftAI plugin = KilacraftAI.getInstance();
        return plugin != null ? plugin.getLlmManager().getCurrentProvider() : null;
    }

    /**
     * 整文件能进一次创作窗口时返回全文件读取结果，否则 null（走大文件定位路径）。
     */
    private FileWindowReader.ReadResult readWholeIfSmall(FileOpsComponents c, Path file) throws IOException {
        FileWindowReader.ReadResult r = FileWindowReader.read(file, 1, AUTHOR_WINDOW_LINES, c.maxReadBytes(), c.maxReadLines(), c.protector());
        return r.endLine() >= r.totalLines() ? r : null;
    }

    /**
     * 提取定位调用的候选关键词（容忍数组 search_patterns 与旧单值 search_pattern 两种形态）。
     */
    static List<String> extractPatterns(JsonObject plan) {
        List<String> out = new ArrayList<>();
        if (plan.has("search_patterns") && plan.get("search_patterns").isJsonArray()) {
            for (var e : plan.getAsJsonArray("search_patterns")) {
                if (!e.isJsonNull() && !e.getAsString().isBlank()) {
                    out.add(e.getAsString());
                }
            }
        } else if (plan.has("search_pattern") && plan.get("search_pattern").isJsonPrimitive()) {
            String single = plan.get("search_pattern").getAsString();
            if (!single.isBlank()) {
                out.add(single);
            }
        }
        return out;
    }

    private CompletableFuture<SkillResult> doRead(SkillContext context) {
        String path = SkillEntityHelper.getString(context, "path");
        if (path == null) {
            return CompletableFuture.completedFuture(missingParam("path", I18nService.tr("文件路径")));
        }
        int offset = SkillEntityHelper.getIntClamped(context, "offset", 1, 1, Integer.MAX_VALUE);
        int limit = SkillEntityHelper.getIntClamped(context, "limit", 80, 10, 200);
        return CompletableFuture.supplyAsync(() -> {
            FileOpsComponents c = componentsConfig();
            try {
                Path file = c.sandbox().resolveRead(path);
                if (!Files.isRegularFile(file)) {
                    return SkillResult.failure(I18nService.tr("目标不是文件: {}", path));
                }
                FileWindowReader.ReadResult r = FileWindowReader.read(file, offset, limit, c.maxReadBytes(), c.maxReadLines(), c.protector());
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("path", path);
                data.put("total_lines", r.totalLines());
                data.put("start_line", r.startLine());
                data.put("end_line", r.endLine());
                data.put("truncated", r.truncated());
                String message = I18nService.tr("文件 {}（第 {}-{} 行，共 {} 行）：\n{}", path, r.startLine(), r.endLine(), r.totalLines(), r.numberedText());
                return SkillResult.success(message, data);
            } catch (FileOpsException e) {
                return SkillResult.failure(e.getMessage());
            } catch (IOException e) {
                return SkillResult.failure(I18nService.tr("读取文件失败: {}", e.getMessage()));
            }
        }, FoliaCompat.getIOPool());
    }

    private CompletableFuture<SkillResult> doSearch(SkillContext context) {
        String target = SkillEntityHelper.getString(context, "target");
        if (target == null) {
            return CompletableFuture.completedFuture(missingParam("target", I18nService.tr("文件或目录路径")));
        }
        String pattern = SkillEntityHelper.getString(context, "pattern");
        if (pattern == null) {
            return CompletableFuture.completedFuture(missingParam("pattern", I18nService.tr("搜索关键词")));
        }
        int maxResults = SkillEntityHelper.getIntClamped(context, "max_results", 20, 1, 50);
        return CompletableFuture.supplyAsync(() -> {
            FileOpsComponents c = componentsConfig();
            try {
                Path t = c.sandbox().resolveRead(target);
                if (!Files.exists(t)) {
                    return SkillResult.failure(I18nService.tr("目标文件不存在: {}", target));
                }
                List<FileContentSearcher.SearchHit> hits = FileContentSearcher.search(t, pattern, maxResults);
                List<Map<String, Object>> matchList = new ArrayList<>();
                StringBuilder sb = new StringBuilder();
                for (FileContentSearcher.SearchHit hit : hits) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("file", hit.file());
                    m.put("line", hit.line());
                    m.put("text", c.protector().mask(hit.text()));
                    matchList.add(m);
                    sb.append(hit.file()).append(':').append(hit.line()).append(" | ").append(c.protector().mask(hit.text())).append('\n');
                }
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("matches", matchList);
                data.put("match_count", matchList.size());
                data.put("truncated", matchList.size() >= maxResults);
                if (matchList.isEmpty()) {
                    return SkillResult.success(I18nService.tr("在 {} 中未搜索到「{}」", target, pattern), data);
                }
                String message = I18nService.tr("在 {} 中搜索「{}」命中 {} 处：\n{}", target, pattern, matchList.size(), sb.length() > 0 ? sb.substring(0, sb.length() - 1) : "");
                return SkillResult.success(message, data);
            } catch (FileOpsException e) {
                return SkillResult.failure(e.getMessage());
            } catch (IOException e) {
                return SkillResult.failure(I18nService.tr("搜索失败: {}", e.getMessage()));
            }
        }, FoliaCompat.getIOPool());
    }

    private CompletableFuture<SkillResult> doList(SkillContext context) {
        String dir = SkillEntityHelper.getString(context, "dir", "plugins");
        String pattern = SkillEntityHelper.getString(context, "pattern");
        return CompletableFuture.supplyAsync(() -> {
            FileOpsComponents c = componentsConfig();
            try {
                Path target = c.sandbox().resolveRead(dir);
                if (!Files.isDirectory(target)) {
                    return SkillResult.failure(I18nService.tr("目标不是目录: {}", dir));
                }
                List<Map<String, Object>> entries = new ArrayList<>();
                try (var stream = Files.list(target)) {
                    List<Path> children = stream.sorted().collect(Collectors.toList());
                    for (Path child : children) {
                        if (Files.isSymbolicLink(child)) {
                            continue;
                        }
                        String name = child.getFileName().toString();
                        if (pattern != null && !pattern.isEmpty() && !matchesGlob(name, pattern)) {
                            continue;
                        }
                        Map<String, Object> e = new LinkedHashMap<>();
                        e.put("name", name);
                        e.put("type", Files.isDirectory(child) ? "dir" : "file");
                        e.put("size_bytes", Files.isRegularFile(child) ? Files.size(child) : 0L);
                        entries.add(e);
                    }
                }
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("dir", dir);
                data.put("entries", entries);
                StringBuilder sb = new StringBuilder();
                for (Map<String, Object> e : entries) {
                    sb.append("dir".equals(e.get("type")) ? I18nService.tr("[目录] ") : I18nService.tr("[文件] ")).append(e.get("name"));
                    if (!"dir".equals(e.get("type"))) {
                        sb.append(I18nService.tr("（")).append(humanSize((Long) e.get("size_bytes"))).append(I18nService.tr("）"));
                    }
                    sb.append('\n');
                }
                String message = I18nService.tr("目录 {} 共 {} 项：\n{}", dir, entries.size(), sb.length() > 0 ? sb.substring(0, sb.length() - 1) : "");
                return SkillResult.success(message, data);
            } catch (FileOpsException e) {
                return SkillResult.failure(e.getMessage());
            } catch (IOException e) {
                return SkillResult.failure(I18nService.tr("列目录失败: {}", e.getMessage()));
            }
        }, FoliaCompat.getIOPool());
    }

    private CompletableFuture<SkillResult> doEdit(SkillContext context) {
        String path = SkillEntityHelper.getString(context, "path");
        String oldText = SkillEntityHelper.getString(context, "old_text");
        String newText = SkillEntityHelper.getString(context, "new_text");
        if (path == null) {
            return CompletableFuture.completedFuture(missingParam("path", I18nService.tr("文件路径")));
        }
        if (oldText == null) {
            return CompletableFuture.completedFuture(missingParam("old_text", I18nService.tr("要替换的原文（须与文件内容逐字一致）")));
        }
        if (newText == null) {
            return CompletableFuture.completedFuture(missingParam("new_text", I18nService.tr("替换后的新文本")));
        }
        return CompletableFuture.supplyAsync(() -> executeConfirmedPatch(context, path, oldText, newText), FoliaCompat.getIOPool());
    }

    private CompletableFuture<SkillResult> doWrite(SkillContext context) {
        Player player = context.getPlayer();
        String path = SkillEntityHelper.getString(context, "path");
        String content = SkillEntityHelper.getString(context, "content");
        if (path == null) {
            return CompletableFuture.completedFuture(missingParam("path", I18nService.tr("文件路径")));
        }
        if (content == null) {
            return CompletableFuture.completedFuture(missingParam("content", I18nService.tr("文件完整内容")));
        }
        return CompletableFuture.supplyAsync(() -> {
            if (!checkWritePermission(player)) {
                return SkillResult.failure(I18nService.tr("你没有权限使用此功能: {}", PluginPermissionEnum.SERVER_FILE_WRITE.getNode()));
            }
            FileOpsComponents c = componentsConfig(context);
            boolean creating;
            try {
                creating = !Files.exists(c.sandbox().resolveWrite(path));
            } catch (FileOpsException e) {
                return SkillResult.failure(e.getMessage());
            }
            // 未确认先走确定性校验（不落盘），确认重放才真正写入
            FilePatchExecutor.PatchResult result = context.isConfirmed() ? c.patchExecutor().writeWholeFile(path, content) : c.patchExecutor().dryRunWholeFile(path, content);
            if (!result.isSuccess()) {
                return SkillResult.failure(result.message());
            }
            if (context.isConfirmed()) {
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("path", path);
                data.put("applied", true);
                return SkillResult.success(I18nService.tr("已写入 {}（如为配置文件，可能需重载生效）", path), data);
            }
            // 预览统一为上下文 diff：覆写对照现有内容，新建为全新增行
            if (creating) {
                return SkillResult.needInfo(I18nService.tr("将新建 {}，以下为将写入的内容（+ 为新增行）。回复「确认」执行写入，「取消」放弃。\n{}", path, result.preview()));
            }
            return SkillResult.needInfo(I18nService.tr("将覆写 {}（- 为原文，+ 为新文）。回复「确认」执行写入，「取消」放弃。\n{}", path, result.preview()));
        }, FoliaCompat.getIOPool());
    }

    /**
     * 版本恢复——把文件回滚到某个历史版本（file_revision 版本史 + 备份文件）。
     *
     * <p>不指定 revision 时列出历史版本走 NEED_INFO（玩家回复版本号经续体恢复执行）；
     * 指定 revision 且未确认时出「当前 vs 恢复内容」diff 预览；确认重放真正恢复
     * （先备份当前再回写，恢复本身作为 revert 类型写版本史）。</p>
     */
    private CompletableFuture<SkillResult> doRevert(SkillContext context) {
        Player player = context.getPlayer();
        String path = SkillEntityHelper.getString(context, "path");
        if (path == null) {
            return CompletableFuture.completedFuture(missingParam("path", I18nService.tr("文件路径")));
        }
        int revisionId = SkillEntityHelper.getInt(context, "revision", 0);
        return CompletableFuture.supplyAsync(() -> {
            if (!checkWritePermission(player)) {
                return SkillResult.failure(I18nService.tr("你没有权限使用此功能: {}", PluginPermissionEnum.SERVER_FILE_WRITE.getNode()));
            }
            FileOpsComponents c = componentsConfig(context);
            Path file;
            String fileDisplay;
            try {
                file = c.sandbox().resolveRead(path);
                if (!Files.isRegularFile(file)) {
                    return SkillResult.failure(I18nService.tr("目标不是文件: {}", path));
                }
                // relativize 在符号链接服务器根下可能跨根抛 IAE——降级为全路径展示（版本史按展示路径查询）
                try {
                    fileDisplay = file.startsWith(c.serverRoot()) ? c.serverRoot().relativize(file).toString().replace('\\', '/') : file.toString();
                } catch (IllegalArgumentException e) {
                    fileDisplay = file.toString();
                }
            } catch (FileOpsException e) {
                return SkillResult.failure(e.getMessage());
            }

            List<FileRevisionEntry> history = c.revisions().listByFile(fileDisplay, 10);
            if (history.isEmpty()) {
                return SkillResult.failure(I18nService.tr("未找到 {} 的历史版本记录（可能已被保留策略清理）", fileDisplay));
            }
            if (revisionId <= 0) {
                StringBuilder sb = new StringBuilder();
                for (FileRevisionEntry e : history) {
                    String firstDiffLine = e.getDiffSummary() != null ? e.getDiffSummary().lines().findFirst().orElse("") : "";
                    sb.append(e.getId()).append(I18nService.tr("【")).append(e.getChangeType()).append(I18nService.tr("】")).append(java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(e.getCreatedAt()), java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))).append(firstDiffLine.isEmpty() ? "" : I18nService.tr("：") + firstDiffLine).append('\n');
                }
                return SkillResult.needInfo(I18nService.tr("文件 {} 的历史版本：\n{}回复要恢复的版本编号。", fileDisplay, sb));
            }
            int targetId = revisionId;
            FileRevisionEntry target = history.stream().filter(e -> e.getId() == targetId).findFirst().orElse(null);
            if (target == null) {
                return SkillResult.failure(I18nService.tr("版本 {} 不存在或已清理", revisionId));
            }
            if (target.getOldBackupPath() == null) {
                return SkillResult.failure(I18nService.tr("该版本是新建文件版本，无旧内容可恢复"));
            }
            Path backupFile = c.backupRoot().resolve(target.getOldBackupPath()).normalize();
            if (!backupFile.startsWith(c.backupRoot().toAbsolutePath().normalize()) || Files.isSymbolicLink(backupFile)) {
                return SkillResult.failure(I18nService.tr("版本备份路径非法或不属于内部备份目录"));
            }
            String restored;
            try {
                if (!Files.isRegularFile(backupFile)) {
                    return SkillResult.failure(I18nService.tr("版本 {} 的备份文件缺失", revisionId));
                }
                restored = Files.readString(backupFile, StandardCharsets.UTF_8);
            } catch (IOException e) {
                return SkillResult.failure(I18nService.tr("读取备份失败: {}", e.getMessage()));
            }
            if (!context.isConfirmed()) {
                String current;
                try {
                    current = Files.readString(file, StandardCharsets.UTF_8);
                } catch (IOException e) {
                    return SkillResult.failure(I18nService.tr("读取当前文件失败: {}", e.getMessage()));
                }
                String safeCurrent = c.protector().mask(current);
                String safeRestored = c.protector().mask(restored);
                FileDiffCalculator.RenderedDiff diff = FileDiffCalculator.renderText(safeCurrent, safeRestored, 2, 100);
                String preview = diff.truncated() ? diff.text() + I18nService.tr("\n…（预览截断）") : diff.text();
                return SkillResult.needInfo(I18nService.tr("将 {} 恢复到版本 {}（- 为当前，+ 为恢复后）。回复「确认」执行，「取消」放弃。\n{}", fileDisplay, revisionId, preview));
            }
            FilePatchExecutor.PatchResult result = c.patchExecutor().revert(fileDisplay, restored);
            if (!result.isSuccess()) {
                return SkillResult.failure(result.message());
            }
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("file", fileDisplay);
            data.put("applied", true);
            return SkillResult.success(I18nService.tr("已恢复到版本 {}（原内容已备份）", revisionId), data);
        }, FoliaCompat.getIOPool());
    }

    private CompletableFuture<SkillResult> doApplyIntent(SkillContext context) {
        Player player = context.getPlayer();
        String target = SkillEntityHelper.getString(context, "target");
        String intent = SkillEntityHelper.getString(context, "intent");
        if (target == null) {
            return CompletableFuture.completedFuture(missingParam("target", I18nService.tr("目标文件或目录")));
        }
        if (intent == null) {
            return CompletableFuture.completedFuture(missingParam("intent", I18nService.tr("自然语言修改意图")));
        }
        return CompletableFuture.supplyAsync(() -> runApplyIntent(context, player, target, intent), FoliaCompat.getIOPool());
    }

    private SkillResult runApplyIntent(SkillContext context, Player player, String target, String intent) {
        if (!checkWritePermission(player)) {
            return SkillResult.failure(I18nService.tr("你没有权限使用此功能: {}", PluginPermissionEnum.SERVER_FILE_WRITE.getNode()));
        }
        FileOpsComponents c = componentsConfig(context);
        int[] innerCalls = {0};
        // 确认重放优先命中暂存：落盘玩家见过的那份预览（命中时零 LLM 调用）
        if (context.isConfirmed()) {
            PendingEditStash.StashedEdit stashed = pendingEditStash.claim(player.getUniqueId(), context.getSessionId());
            if (stashed != null) {
                FilePatchExecutor.PatchResult applied = c.patchExecutor().apply(stashed.file(), stashed.oldText(), stashed.newText(), stashed.baseFingerprint());
                if (!applied.isSuccess()) {
                    return SkillResult.failure(applied.message());
                }
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("file", stashed.file());
                data.put("applied", true);
                return SkillResult.success(I18nService.tr("已按意图修改 {}（原文件已备份）", stashed.file()), data);
            }
            // 暂存落空（过期/重启）：重新推导，但推导成功后只重新预览（下方 confirmed 分支走 needInfo）
        }
        LLMProvider provider = resolveProvider();
        if (provider == null) {
            return SkillResult.failure(I18nService.tr("LLM Provider 未初始化，无法执行语义修改"));
        }
        try {
            Path resolved = c.sandbox().resolveRead(target);
            Path file;
            List<String> patterns = null;
            if (Files.isDirectory(resolved)) {
                // DISCOVER：目录目标先经定位调用选文件
                JsonObject plan = parseInnerLoopJson(callInnerLoop(provider, player, context.getSessionId(), LOCATE_SYSTEM_PROMPT, buildLocateUserContent(intent, target, resolved, c), innerCalls, c.applyMaxCalls()));
                file = c.sandbox().resolveRead(plan.has("file") && !plan.get("file").isJsonNull() ? plan.get("file").getAsString() : target);
                patterns = extractPatterns(plan);
            } else {
                file = resolved;
            }
            if (!Files.isRegularFile(file)) {
                return SkillResult.failure(I18nService.tr("目标不是文件: {}", file));
            }
            // relativize 在符号链接服务器根下可能跨根抛 IAE——降级为全路径展示（版本史按展示路径查询）
            String fileDisplay;
            try {
                fileDisplay = file.startsWith(c.serverRoot()) ? c.serverRoot().relativize(file).toString().replace('\\', '/') : file.toString();
            } catch (IllegalArgumentException e) {
                fileDisplay = file.toString();
            }

            // 尺寸自适应：整文件能进一次创作窗口时直读，LLM 拿带行号全文自行定位（零定位调用）；
            // 大文件才走多候选 grep 定位——候选逐个本地尝试不烧 LLM，全 miss 才重新规划
            FileWindowReader.ReadResult wholeFile = readWholeIfSmall(c, file);
            int hitLine = 0;
            if (wholeFile == null) {
                String locateFeedback = null;
                for (int attempt = 1; attempt <= c.applyMaxRounds() && hitLine == 0; attempt++) {
                    if (patterns == null || patterns.isEmpty()) {
                        JsonObject plan = parseInnerLoopJson(callInnerLoop(provider, player, context.getSessionId(), LOCATE_SYSTEM_PROMPT, buildLocateUserContent(intent, target, resolved, c) + (locateFeedback == null ? "" : "\n" + I18nService.tr("[上一轮反馈] ") + locateFeedback), innerCalls, c.applyMaxCalls()));
                        patterns = extractPatterns(plan);
                    }
                    for (String candidate : patterns) {
                        List<FileContentSearcher.SearchHit> hits = FileContentSearcher.search(file, candidate, 10);
                        if (!hits.isEmpty()) {
                            hitLine = hits.get(0).line();
                            break;
                        }
                    }
                    if (hitLine == 0) {
                        locateFeedback = I18nService.tr("候选关键词「{}」均无命中，请换一批更可能出现在目标行附近的短词", String.join(I18nService.tr("、"), patterns));
                        patterns = null;
                    }
                }
                if (hitLine == 0) {
                    return SkillResult.failure(I18nService.tr("定位失败：候选关键词在 {} 中均无命中", target));
                }
            }

            String feedback = null;
            for (int round = 1; round <= c.applyMaxRounds(); round++) {
                int around = round == 1 ? 30 : 60;
                FileWindowReader.ReadResult window = wholeFile != null ? wholeFile : FileWindowReader.read(file, Math.max(1, hitLine - around), 80 + around, c.maxReadBytes(), c.maxReadLines(), c.protector());

                String patchJson = callInnerLoop(provider, player, context.getSessionId(), PATCH_SYSTEM_PROMPT, buildPatchUserContent(intent, window.numberedText(), feedback), innerCalls, c.applyMaxCalls());
                JsonObject patch = parseInnerLoopJson(patchJson);
                String oldText = patch.has("old_text") ? patch.get("old_text").getAsString() : null;
                String newText = patch.has("new_text") ? patch.get("new_text").getAsString() : null;
                if (oldText == null || oldText.isBlank() || newText == null) {
                    if (round >= c.applyMaxRounds()) {
                        return SkillResult.failure(I18nService.tr("内环未能产出有效的编辑指令"));
                    }
                    feedback = I18nService.tr("上一轮输出的 old_text/new_text 无效，请严格按 JSON 契约输出");
                    continue;
                }

                FilePatchExecutor.PatchResult validation = c.patchExecutor().dryRun(fileDisplay, oldText, newText);
                if (validation.isSuccess()) {
                    // 暂存推导结果：确认重放时 claim 原样落盘，保证预览=应用。
                    // 同时保存文件指纹，阻止预览后外部修改被静默覆盖。
                    pendingEditStash.put(player.getUniqueId(), context.getSessionId(), new PendingEditStash.StashedEdit(fileDisplay, oldText, newText, FileFingerprint.of(file)));
                    String message = context.isConfirmed() ? I18nService.tr("原变更预览（文件 {}）已过期，请重新确认以下变更（- 为原文，+ 为新文）。回复「确认」执行，「取消」放弃。\n{}", fileDisplay, validation.preview()) : I18nService.tr("将修改 {}，以下为变更预览（- 为原文，+ 为新文）。回复「确认」执行，「取消」放弃。\n{}", fileDisplay, validation.preview());
                    return SkillResult.needInfo(message);
                }
                feedback = validation.message();
            }
            return SkillResult.failure(I18nService.tr("内环 {} 轮内未产出可应用的修改，最后问题：{}", c.applyMaxRounds(), feedback));
        } catch (FileOpsException e) {
            return SkillResult.failure(e.getMessage());
        } catch (IOException e) {
            return SkillResult.failure(I18nService.tr("内环执行失败: {}", e.getMessage()));
        }
    }

    private String buildLocateUserContent(String intent, String target, Path resolved, FileOpsComponents c) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append(I18nService.tr("[修改意图] ")).append(intent).append('\n');
        if (Files.isDirectory(resolved)) {
            sb.append(I18nService.tr("[目标目录 {} 的文件列表]", target)).append('\n');
            try (var stream = Files.walk(resolved, 3)) {
                List<String> files = stream.filter(f -> !Files.isSymbolicLink(f)).filter(Files::isRegularFile).map(f -> c.serverRoot().relativize(f).toString().replace('\\', '/')).limit(100).toList();
                files.forEach(f -> sb.append("- ").append(f).append('\n'));
            }
        } else {
            sb.append(I18nService.tr("[目标文件] ")).append(target).append('\n');
        }
        sb.append('\n').append(I18nService.tr("请输出定位方案 JSON。"));
        return sb.toString();
    }

    private String buildPatchUserContent(String intent, String numberedWindow, String feedback) {
        StringBuilder sb = new StringBuilder();
        sb.append(I18nService.tr("[修改意图] ")).append(intent).append("\n\n");
        sb.append(I18nService.tr("[文件片段（带行号，| 前是行号不属于内容）]")).append('\n').append(numberedWindow).append('\n');
        if (feedback != null) {
            sb.append('\n').append(I18nService.tr("[上一轮问题] ")).append(feedback).append('\n');
        }
        sb.append('\n').append(I18nService.tr("请输出编辑指令 JSON。"));
        return sb.toString();
    }

    /**
     * 内环 LLM 调用：经治理标准入口，单次调用按配置超时（超时取消底层调用并视为本轮失败）；
     * callCounter/maxCalls 为共享调用预算（定位与创作共同计数）。
     */
    private String callInnerLoop(LLMProvider provider, Player player, long sessionId, String systemPrompt, String userContent, int[] callCounter, int maxCalls) {
        if (callCounter != null && ++callCounter[0] > maxCalls) {
            throw new FileOpsException(I18nService.tr("内环已达到最大模型调用次数 {}", maxCalls));
        }
        FileOpsComponents c = componentsConfig();
        CompletableFuture<String> future = SkillInternalCallSupport.call(provider, systemPrompt, userContent, player, player != null ? player.getUniqueId() : null, sessionId, player != null ? player.getName() : LOG_PREFIX, LOG_PREFIX, CacheCallTypeEnum.FILE_APPLY);
        try {
            return future.get(c.applyCallTimeoutSeconds(), TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            if (player != null) {
                provider.cancelInFlight(player.getUniqueId(), sessionId);
            }
            throw new FileOpsException(I18nService.tr("内环模型调用超时（{} 秒）", c.applyCallTimeoutSeconds()));
        } catch (Exception e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            throw new FileOpsException(I18nService.tr("内环模型调用失败: {}", cause.getMessage()));
        }
    }

    /**
     * file_edit 的确认流执行体（含写权限复查）：未确认先 dryRun 出 diff 预览走 NEED_INFO，
     * 确认重放时真正落盘。
     */
    private SkillResult executeConfirmedPatch(SkillContext context, String path, String oldText, String newText) {
        Player player = context.getPlayer();
        if (!checkWritePermission(player)) {
            return SkillResult.failure(I18nService.tr("你没有权限使用此功能: {}", PluginPermissionEnum.SERVER_FILE_WRITE.getNode()));
        }
        FileOpsComponents c = componentsConfig(context);
        FilePatchExecutor.PatchResult result = context.isConfirmed() ? c.patchExecutor().apply(path, oldText, newText) : c.patchExecutor().dryRun(path, oldText, newText);
        if (!result.isSuccess()) {
            return SkillResult.failure(result.message());
        }
        if (context.isConfirmed()) {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("path", path);
            data.put("applied", true);
            return SkillResult.success(I18nService.tr("已修改 {}（原文件已备份）", path), data);
        }
        return SkillResult.needInfo(I18nService.tr("将修改 {}，以下为变更预览（- 为原文，+ 为新文）。回复「确认」执行，「取消」放弃。\n{}", path, result.preview()));
    }

    private boolean checkWritePermission(Player player) {
        return player != null && player.hasPermission(PluginPermissionEnum.SERVER_FILE_WRITE.getNode());
    }

    private static SkillResult missingParam(String name, String desc) {
        return SkillResult.failure(I18nService.tr("缺少参数: {}（{}）", name, desc));
    }

    private static boolean matchesGlob(String name, String glob) {
        String regex = glob.replace(".", "\\.").replace("*", ".*").replace("?", ".");
        return name.matches(regex);
    }

    private static String humanSize(long bytes) {
        if (bytes < 1024) {
            return bytes + "B";
        }
        if (bytes < 1024 * 1024) {
            return bytes / 1024 + "KB";
        }
        return bytes / 1024 / 1024 + "MB";
    }

    /**
     * 从可能含围栏或杂文的响应中提取最外层 JSON 对象（与裁决解析同款容错）。
     */
    static JsonObject parseInnerLoopJson(String raw) {
        try {
            String trimmed = raw == null ? "" : raw.trim();
            if (trimmed.startsWith("```")) {
                int firstNewline = trimmed.indexOf('\n');
                if (firstNewline > 0) {
                    trimmed = trimmed.substring(firstNewline + 1);
                }
                int lastFence = trimmed.lastIndexOf("```");
                if (lastFence > 0) {
                    trimmed = trimmed.substring(0, lastFence);
                }
                trimmed = trimmed.trim();
            }
            int start = trimmed.indexOf('{');
            int end = trimmed.lastIndexOf('}');
            if (start >= 0 && end > start) {
                trimmed = trimmed.substring(start, end + 1);
            }
            return JsonParser.parseString(trimmed).getAsJsonObject();
        } catch (Exception e) {
            PluginLoggerUtil.debug(LOG_PREFIX, I18nService.tr("内环输出 JSON 解析失败: {}"), e.getMessage());
            throw new FileOpsException(I18nService.tr("内环模型返回格式异常"));
        }
    }
}
