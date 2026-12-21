package com.zm.kilacraftAI.common.util;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.i18n.I18nService;
import com.zm.kilacraftAI.i18n.LanguageProfile;
import com.zm.kilacraftAI.i18n.LanguageRegistry;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.yaml.snakeyaml.Yaml;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Stream;

/**
 * 配置资源文件工具类
 * 统一处理内置配置文件/知识文件的拷贝逻辑，并提供可定制语言资源的加载链：
 * JAR 基线 → 英文 catalog → 当前语言 catalog → 数据目录外部覆盖。
 *
 * @author Zm_Mmm
 * @since 2026-04-17
 */
public class ConfigResourceUtil {

    private static final String LOG_MODULE = "配置管理";

    /**
     * 翻译 catalog 的根目录：{@code i18n/<语言代码>/} 下按基线相对路径镜像存放的稀疏翻译
     */
    private static final String CATALOG_ROOT = "i18n/";

    /**
     * 定位插件 JAR 用的锚点资源：部分打包方式不产生目录项，不能只靠目录资源定位 JAR
     */
    private static final String JAR_ANCHOR_RESOURCE = "plugin.yml";

    /**
     * catalog 快照缓存：类加载器 → 语言代码 →（资源路径 → 稀疏翻译树）。
     * 一门语言的全部文件解析完成后才发布，读取方不会看到半成品；{@link #invalidateCatalogs()} 清空后按需重建。
     */
    private static final Map<ClassLoader, Map<String, Map<String, Map<String, Object>>>> CATALOGS = new WeakHashMap<>();

    /**
     * 私有构造函数,防止实例化
     */
    private ConfigResourceUtil() {
    }

    /**
     * 保存内置资源文件(如果目标文件不存在)
     *
     * <p>标准行为: 仅当目标文件不存在时,从JAR包中拷贝资源文件</p>
     *
     * @param plugin       插件实例
     * @param resourcePath 资源文件路径(相对于resources目录)
     */
    public static void saveDefaultResource(KilacraftAI plugin, String resourcePath) {
        // 计算目标文件路径
        File targetFile = new File(plugin.getDataFolder(), resourcePath);

        // 文件已存在,不覆盖
        if (targetFile.exists()) {
            return;
        }

        // 确保父目录存在
        File parentDir = targetFile.getParentFile();
        if (parentDir != null && !parentDir.exists()) {
            parentDir.mkdirs();
        }

        // 拷贝资源文件
        try {
            plugin.saveResource(resourcePath, false);
            PluginLoggerUtil.info(LOG_MODULE, "已创建默认配置文件: {}", targetFile.getName());
        } catch (Exception e) {
            PluginLoggerUtil.error(LOG_MODULE, I18nService.tr("创建配置文件失败: {}", resourcePath), e);
        }
    }

    /**
     * 保存内置资源文件到指定目录(如果目标文件不存在)
     *
     * <p>适用于非标准路径的资源文件(如 skills/bukkit/apis.yml)</p>
     *
     * @param plugin       插件实例
     * @param resourcePath 资源文件路径(相对于resources目录)
     * @param targetDir    目标目录(如 skills/bukkit/)
     */
    public static void saveDefaultResourceToDir(KilacraftAI plugin, String resourcePath, File targetDir) {
        // 计算目标文件
        String fileName = resourcePath.contains("/") ? resourcePath.substring(resourcePath.lastIndexOf('/') + 1) : resourcePath;
        File targetFile = new File(targetDir, fileName);

        // 文件已存在,不覆盖
        if (targetFile.exists()) {
            return;
        }

        // 确保目标目录存在
        if (!targetDir.exists()) {
            targetDir.mkdirs();
        }

        // 拷贝资源文件
        try {
            plugin.saveResource(resourcePath, false);
            PluginLoggerUtil.info(LOG_MODULE, "已创建默认配置文件: {}", targetFile.getName());
        } catch (Exception e) {
            PluginLoggerUtil.error(LOG_MODULE, I18nService.tr("创建配置文件失败: {}", resourcePath), e);
        }
    }

    /**
     * 功能配置文件缺失时的统一提示：Manager 走代码默认，重启后由 {@link FunctionalConfigFiles} 补齐
     */
    public static void warnMissingFunctionalConfig(String fileName) {
        PluginLoggerUtil.warn(LOG_MODULE, "配置文件 {} 缺失，使用内置默认值，重启后自动补齐", fileName);
    }

    /**
     * 安装包内 {@code config.yml} 的 {@code settings.language}（构建时按发布渠道注入），即功能配置的生成语言。
     * 读不到时退回默认语言。
     */
    public static String jarDefaultLanguage(ClassLoader loader) {
        try (InputStream in = loader.getResourceAsStream("config.yml")) {
            Object loaded = in != null ? new Yaml().load(in) : null;
            if (loaded instanceof Map<?, ?> map && map.get("settings") instanceof Map<?, ?> settings && settings.get("language") != null) {
                return String.valueOf(settings.get("language"));
            }
        } catch (Exception e) {
            PluginLoggerUtil.error(LOG_MODULE, I18nService.tr("加载 {} 失败", "config.yml"), e);
        }
        return LanguageRegistry.defaultCode();
    }

    /**
     * 判断 JAR 内是否存在指定资源（不保留流）
     */
    public static boolean hasResource(KilacraftAI plugin, String resourcePath) {
        try (InputStream in = plugin.getResource(resourcePath)) {
            return in != null;
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * 临时文件 + 原子改名写入：读方不会看到半截文件。文件系统不支持原子移动时退化为普通替换
     * （内容此时已完整写入临时文件，仍能防半写）。
     *
     * @throws IOException 写入或改名失败；临时文件已清理，目标文件保持原样
     */
    public static void writeAtomically(Path target, byte[] content) throws IOException {
        Path parent = target.toAbsolutePath().getParent();
        Files.createDirectories(parent);
        Path tmp = Files.createTempFile(parent, target.getFileName().toString(), ".tmp");
        try {
            Files.write(tmp, content);
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    /**
     * 解析当前语言对应的可定制资源文件名：JAR 与数据目录都不存在时回退英文版本并告警。
     *
     * @param baseName  不含语言后缀的文件基名（可含目录，如 {@code commands/commands}）
     * @param extension 扩展名（如 {@code .yml}、{@code .md}）
     */
    public static String resolveLocalizedResource(KilacraftAI plugin, String baseName, String extension) {
        LanguageProfile profile = LanguageRegistry.current();
        String fileName = baseName + profile.resourceSuffix() + extension;
        if (profile.sourceLanguage() || hasResource(plugin, fileName) || new File(plugin.getDataFolder(), fileName).isFile()) {
            return fileName;
        }
        LanguageProfile fallbackProfile = LanguageRegistry.fallbackProfile();
        if (fallbackProfile.code().equals(profile.code())) {
            return fileName;
        }
        String fallback = baseName + fallbackProfile.resourceSuffix() + extension;
        PluginLoggerUtil.warn(LOG_MODULE, I18nService.tr("语言资源 {} 不存在，回退为 {}", fileName, fallback));
        return fallback;
    }

    /**
     * 读取 JAR 内基线 YAML 并与数据目录外部文件深度合并。
     *
     * <p>映射递归合并（外部同名 key 覆盖，未出现的基线 key 保留），列表与标量整体替换；
     * 只影响内存配置对象，不回写外部文件。外部文件不存在时按现有规则创建一份默认文件。</p>
     *
     * @param plugin       插件实例
     * @param resourcePath 资源路径（同时是数据目录相对路径）
     * @return 合并后的配置；读取或解析失败时降级为可用的那一份（基线优先）
     */
    public static FileConfiguration loadMergedYaml(KilacraftAI plugin, String resourcePath) {
        Yaml yaml = new Yaml();
        Map<String, Object> merged = new LinkedHashMap<>();

        try (InputStream base = plugin.getResource(resourcePath)) {
            if (base != null) {
                Object loaded = yaml.load(base);
                if (loaded instanceof Map<?, ?> map) {
                    merged = copyMap(map);
                } else if (loaded != null) {
                    PluginLoggerUtil.warn(LOG_MODULE, I18nService.tr("加载 {} 失败", resourcePath));
                }
            }
        } catch (Exception e) {
            PluginLoggerUtil.error(LOG_MODULE, I18nService.tr("加载 {} 失败", resourcePath), e);
        }

        saveDefaultResource(plugin, resourcePath);

        File externalFile = new File(plugin.getDataFolder(), resourcePath);
        if (externalFile.isFile()) {
            try (InputStream external = Files.newInputStream(externalFile.toPath())) {
                Object loaded = yaml.load(external);
                if (loaded instanceof Map<?, ?> map) {
                    mergeInto(merged, map);
                } else if (loaded != null) {
                    PluginLoggerUtil.warn(LOG_MODULE, I18nService.tr("加载 {} 失败", resourcePath));
                }
            } catch (Exception e) {
                PluginLoggerUtil.error(LOG_MODULE, I18nService.tr("加载 {} 失败", resourcePath), e);
            }
        }

        return toConfiguration(merged, resourcePath);
    }

    /**
     * 把合并后的映射包装成 Bukkit 配置对象，供按路径取值的调用方使用；无法序列化时返回空配置
     */
    public static FileConfiguration toConfiguration(Map<String, Object> merged, String resourcePath) {
        try {
            return YamlConfiguration.loadConfiguration(new StringReader(new Yaml().dump(merged)));
        } catch (Exception e) {
            PluginLoggerUtil.error(LOG_MODULE, I18nService.tr("加载 {} 失败", resourcePath), e);
            return new YamlConfiguration();
        }
    }

    private static Map<String, Object> copyMap(Map<?, ?> source) {
        Map<String, Object> copy = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : source.entrySet()) {
            copy.put(String.valueOf(entry.getKey()), copyValue(entry.getValue()));
        }
        return copy;
    }

    private static Object copyValue(Object value) {
        if (value instanceof Map<?, ?> map) {
            return copyMap(map);
        }
        if (value instanceof List<?> list) {
            List<Object> copy = new ArrayList<>(list.size());
            for (Object item : list) {
                copy.add(copyValue(item));
            }
            return copy;
        }
        return value;
    }

    private static void mergeInto(Map<String, Object> base, Map<?, ?> overlay) {
        for (Map.Entry<?, ?> entry : overlay.entrySet()) {
            String key = String.valueOf(entry.getKey());
            Object baseValue = base.get(key);
            Object overlayValue = entry.getValue();
            if (baseValue instanceof Map<?, ?> baseMap && overlayValue instanceof Map<?, ?> overlayMap) {
                mergeMap(baseMap, overlayMap);
            } else {
                base.put(key, copyValue(overlayValue));
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static void mergeMap(Map<?, ?> base, Map<?, ?> overlay) {
        mergeInto((Map<String, Object>) base, overlay);
    }

    /**
     * 四级链合并某份 YAML 资源：JAR 基线 → 英文 catalog → 当前语言 catalog → 数据目录外部覆盖。
     *
     * <p>映射递归合并，标量与列表整体替换。源语言不叠 catalog，英文只叠一次，其他语言先英文再当前语言，
     * 新语言因此自动获得英文回退；外部文件与 catalog 都只覆盖写到的 key，删除的 key 会从基线补回。
     * 外部文件与基础路径同名（{@code language.yml}、{@code skills/<包>/<技能>.yml}），没有语言后缀。</p>
     *
     * @param loader       提供基线与 catalog 的类加载器（插件 JAR）
     * @param dataFolder   数据目录
     * @param resourcePath 基础路径，同时是外部覆盖文件相对数据目录的路径
     * @return 合并后的新映射；任一环节读取或解析失败时返回其余环节的结果
     */
    public static Map<String, Object> loadMergedMap(ClassLoader loader, Path dataFolder, String resourcePath) {
        Map<String, Object> merged = new LinkedHashMap<>();
        try (InputStream base = loader.getResourceAsStream(resourcePath)) {
            if (base != null) {
                Object loaded = new Yaml().load(base);
                if (loaded instanceof Map<?, ?> map) {
                    merged = copyMap(map);
                } else if (loaded != null) {
                    PluginLoggerUtil.warn(LOG_MODULE, I18nService.tr("加载 {} 失败", resourcePath));
                }
            }
        } catch (Exception e) {
            PluginLoggerUtil.error(LOG_MODULE, I18nService.tr("加载 {} 失败", resourcePath), e);
        }

        LanguageProfile profile = LanguageRegistry.current();
        if (!profile.sourceLanguage()) {
            if (!LanguageProfile.FALLBACK_CODE.equals(profile.code())) {
                mergeInto(merged, catalog(loader, LanguageProfile.FALLBACK_CODE).getOrDefault(resourcePath, Map.of()));
            }
            mergeInto(merged, catalog(loader, profile.code()).getOrDefault(resourcePath, Map.of()));
        }

        Path external = dataFolder.resolve(resourcePath);
        if (Files.isRegularFile(external)) {
            try (InputStream in = Files.newInputStream(external)) {
                Object loaded = new Yaml().load(in);
                if (loaded instanceof Map<?, ?> map) {
                    mergeInto(merged, map);
                } else if (loaded != null) {
                    PluginLoggerUtil.warn(LOG_MODULE, I18nService.tr("加载 {} 失败", resourcePath));
                }
            } catch (Exception e) {
                PluginLoggerUtil.error(LOG_MODULE, I18nService.tr("加载 {} 失败", resourcePath), e);
            }
        }
        return merged;
    }

    /**
     * {@link #loadMergedMap(ClassLoader, Path, String)} 的插件入口
     */
    public static Map<String, Object> loadMergedMap(KilacraftAI plugin, String resourcePath) {
        return loadMergedMap(plugin.getClass().getClassLoader(), plugin.getDataFolder().toPath(), resourcePath);
    }

    /**
     * 清空 catalog 缓存，下一次读取时按当前语言重建（语言切换与 reload 时调用）
     */
    public static void invalidateCatalogs() {
        synchronized (CATALOGS) {
            CATALOGS.clear();
        }
    }

    /**
     * 某门语言的 catalog 快照：资源路径 → 稀疏翻译树。按类加载器与语言缓存，整门语言解析完成后才发布。
     *
     * @param loader 提供 catalog 的类加载器（插件 JAR）
     * @param code   语言代码；没有该语言的目录时为空快照
     */
    public static Map<String, Map<String, Object>> catalog(ClassLoader loader, String code) {
        synchronized (CATALOGS) {
            return CATALOGS.computeIfAbsent(loader, key -> new HashMap<>()).computeIfAbsent(code, key -> loadCatalog(loader, key));
        }
    }

    /**
     * 解析一门语言的全部 catalog 文件。Markdown 等非 YAML 资源不在这里：它们整文件选择，不参与合并。
     */
    private static Map<String, Map<String, Object>> loadCatalog(ClassLoader loader, String code) {
        String root = CATALOG_ROOT + code + "/";
        Map<String, Map<String, Object>> trees = new LinkedHashMap<>();
        for (String path : listResourceFiles(loader, root.substring(0, root.length() - 1))) {
            if (!path.endsWith(".yml")) {
                continue;
            }
            try (InputStream in = loader.getResourceAsStream(path)) {
                Object loaded = in != null ? new Yaml().load(in) : null;
                if (loaded instanceof Map<?, ?> map) {
                    trees.put(path.substring(root.length()), copyMap(map));
                } else if (loaded != null) {
                    PluginLoggerUtil.warn(LOG_MODULE, I18nService.tr("加载 {} 失败", path));
                }
            } catch (Exception e) {
                PluginLoggerUtil.error(LOG_MODULE, I18nService.tr("加载 {} 失败", path), e);
            }
        }
        return Map.copyOf(trees);
    }

    /**
     * 列出类加载器可见的某资源目录下的全部文件，返回以 {@code /} 分隔、含目录前缀的资源路径（已排序）。
     *
     * <p>同时支持 {@code jar:} 与目录两种类加载器：前者是服务器上的插件，后者是单测与 IDE。
     * JAR 内没有对应目录时返回空列表。</p>
     *
     * @param loader    类加载器
     * @param directory 资源目录（如 {@code skills}、{@code i18n/en}）
     */
    public static List<String> listResourceFiles(ClassLoader loader, String directory) {
        String prefix = directory.endsWith("/") ? directory : directory + "/";
        String name = prefix.substring(0, prefix.length() - 1);
        URL url = loader.getResource(name);
        if (url != null && "file".equals(url.getProtocol())) {
            return listDirectory(url, prefix);
        }
        return listJarDirectory(loader, url, prefix);
    }

    /**
     * {@link #listResourceFiles(ClassLoader, String)} 的插件入口
     */
    public static List<String> listResourceFiles(KilacraftAI plugin, String directory) {
        return listResourceFiles(plugin.getClass().getClassLoader(), directory);
    }

    private static List<String> listDirectory(URL url, String prefix) {
        try {
            Path root = Paths.get(url.toURI());
            try (Stream<Path> files = Files.walk(root)) {
                return files.filter(Files::isRegularFile).sorted().map(path -> prefix + root.relativize(path).toString().replace('\\', '/')).toList();
            }
        } catch (IOException | URISyntaxException e) {
            PluginLoggerUtil.error(LOG_MODULE, I18nService.tr("扫描内置资源目录失败: {}", prefix), e);
            return List.of();
        }
    }

    /**
     * 枚举 JAR 内的目录：优先用目录资源定位 JAR，JAR 没有目录项时退回锚点资源。
     * 文件系统由本次调用打开时用完即关（Windows 上未关闭的句柄会让 JAR 无法替换），已存在的则不动。
     */
    private static List<String> listJarDirectory(ClassLoader loader, URL directoryUrl, String prefix) {
        URL anchor = directoryUrl != null && "jar".equals(directoryUrl.getProtocol()) ? directoryUrl : loader.getResource(JAR_ANCHOR_RESOURCE);
        if (anchor == null || !"jar".equals(anchor.getProtocol())) {
            return List.of();
        }
        String spec = anchor.toString();
        int separator = spec.lastIndexOf("!/");
        if (separator < 0) {
            return List.of();
        }
        URI jarUri = URI.create(spec.substring(0, separator + 2));
        synchronized (ConfigResourceUtil.class) {
            FileSystem fs = null;
            boolean opened = false;
            try {
                try {
                    fs = FileSystems.getFileSystem(jarUri);
                } catch (FileSystemNotFoundException e) {
                    try {
                        fs = FileSystems.newFileSystem(jarUri, Collections.emptyMap());
                        opened = true;
                    } catch (FileSystemAlreadyExistsException openedElsewhere) {
                        // 判空与打开之间被别处抢先打开：沿用对方打开的文件系统，不关闭它
                        fs = FileSystems.getFileSystem(jarUri);
                    }
                }
                Path dir = fs.getPath(prefix.substring(0, prefix.length() - 1));
                if (!Files.isDirectory(dir)) {
                    return List.of();
                }
                try (Stream<Path> files = Files.walk(dir)) {
                    return files.filter(Files::isRegularFile).sorted().map(path -> prefix + dir.relativize(path).toString().replace('\\', '/')).toList();
                }
            } catch (IOException | IllegalArgumentException e) {
                PluginLoggerUtil.error(LOG_MODULE, I18nService.tr("扫描内置资源目录失败: {}", prefix), e);
                return List.of();
            } finally {
                if (opened && fs != null) {
                    try {
                        fs.close();
                    } catch (IOException e) {
                        PluginLoggerUtil.warn(LOG_MODULE, I18nService.tr("关闭 JAR 文件系统失败: {}", jarUri));
                    }
                }
            }
        }
    }

    /**
     * 批量保存内置资源目录下的所有文件(仅当目标文件不存在时才复制)
     *
     * <p>扫描 JAR 包中指定资源目录下的所有文件，逐一调用 saveDefaultResource。</p>
     * <p>适用于 knowledge/ 等需要整体复制且后续可能新增文件的场景。</p>
     *
     * @param plugin      插件实例
     * @param resourceDir 资源目录路径(如 "knowledge")
     */
    public static void saveDefaultResourceDir(KilacraftAI plugin, String resourceDir) {
        saveDefaultResourceDir(plugin, resourceDir, Integer.MAX_VALUE);
    }

    /**
     * 批量保存内置资源目录下的文件(仅当目标文件不存在时才复制)
     *
     * <p>扫描 JAR 包中指定资源目录下的文件，逐一调用 saveDefaultResource。</p>
     * <p>maxDepth=1 表示只扫描根目录文件，不递归子目录（用于按语言过滤资源）。</p>
     *
     * @param plugin      插件实例
     * @param resourceDir 资源目录路径(如 "knowledge")
     * @param maxDepth    最大递归深度（1=仅根目录文件）
     */
    public static void saveDefaultResourceDir(KilacraftAI plugin, String resourceDir, int maxDepth) {
        var resource = plugin.getClass().getClassLoader().getResource(resourceDir);
        if (resource == null) {
            return;
        }

        try {
            URI uri = resource.toURI();
            try (FileSystem fs = FileSystems.newFileSystem(uri, Collections.emptyMap())) {
                Path jarDir = fs.getPath(resourceDir);
                try (Stream<Path> stream = Files.walk(jarDir, maxDepth)) {
                    stream.filter(Files::isRegularFile).forEach(path -> {
                        String relative = jarDir.relativize(path).toString();
                        String resourcePath = resourceDir + "/" + relative.replace('\\', '/');
                        saveDefaultResource(plugin, resourcePath);
                    });
                }
            }
        } catch (URISyntaxException | IOException e) {
            PluginLoggerUtil.error(LOG_MODULE, I18nService.tr("扫描内置资源目录失败: {}", resourceDir), e);
        }
    }
}
