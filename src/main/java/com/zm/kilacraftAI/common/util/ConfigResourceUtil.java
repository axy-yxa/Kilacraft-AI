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
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Stream;

/**
 * 配置资源文件工具类
 * 统一处理内置配置文件/知识文件的拷贝逻辑
 *
 * @author Zm_Mmm
 * @since 2026-04-17
 */
public class ConfigResourceUtil {

    private static final String LOG_MODULE = "配置管理";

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

        try {
            return YamlConfiguration.loadConfiguration(new StringReader(yaml.dump(merged)));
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
