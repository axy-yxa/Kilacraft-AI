package com.zm.kilacraftAI.config;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.i18n.I18nService;
import com.zm.kilacraftAI.i18n.LanguageProfile;
import com.zm.kilacraftAI.i18n.LanguageRegistry;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;

/**
 * 配置树结构版本检查，只在 {@code onEnable} 最早处运行，早于任何 Manager 读取配置。
 *
 * <p>行为由数据目录里的 {@value ConfigSchemaMarker#FILE_NAME} 决定：</p>
 * <ul>
 *   <li>没有标记也没有功能配置：全新初始化，按安装包默认语言生成，最后写标记；</li>
 *   <li>标记等于当前版本：只补齐缺失的文件，语言取标记记录的生成语言；</li>
 *   <li>其余情形（没有标记但已有配置、版本更低或更高）：不改动任何文件。</li>
 * </ul>
 *
 * @author Zm_Mmm
 * @since 2026-12-21
 */
public final class ConfigSchemaMigration {

    private static final String LOG_MODULE = "配置管理";

    private ConfigSchemaMigration() {
    }

    /**
     * 按数据目录的标记补齐功能配置。必须在语言引导之后、各 Manager 构造之前调用
     */
    public static void prepare(KilacraftAI plugin) {
        prepare(plugin.getClass().getClassLoader(), plugin.getDataFolder().toPath(), plugin.getDescription().getVersion());
    }

    static void prepare(ClassLoader loader, Path dataFolder, String pluginVersion) {
        ConfigSchemaMarker.Marker marker = ConfigSchemaMarker.read(dataFolder);
        if (marker == null) {
            if (hasFunctionalConfig(dataFolder)) {
                PluginLoggerUtil.warn(LOG_MODULE, "数据目录已有配置文件但没有 {}，本次启动未改动任何文件", ConfigSchemaMarker.FILE_NAME);
                return;
            }
            new FunctionalConfigFiles(loader).generate(dataFolder, LanguageRegistry.current(), true);
            writeMarker(dataFolder, pluginVersion, LanguageRegistry.current());
            return;
        }
        if (marker.schema() != ConfigSchemaMarker.CURRENT_SCHEMA) {
            PluginLoggerUtil.warn(LOG_MODULE, "配置结构版本为 {}，当前插件支持 {}，本次启动未改动任何文件", marker.schema(), ConfigSchemaMarker.CURRENT_SCHEMA);
            return;
        }
        LanguageProfile generated = marker.language().isBlank() ? LanguageRegistry.current() : LanguageRegistry.of(marker.language());
        new FunctionalConfigFiles(loader).generate(dataFolder, generated, true);
    }

    private static boolean hasFunctionalConfig(Path dataFolder) {
        return FunctionalConfigFiles.FILES.stream().anyMatch(file -> Files.exists(dataFolder.resolve(file)));
    }

    private static void writeMarker(Path dataFolder, String pluginVersion, LanguageProfile language) {
        try {
            ConfigSchemaMarker.write(dataFolder, new ConfigSchemaMarker.Marker(ConfigSchemaMarker.CURRENT_SCHEMA, pluginVersion, language.code(), OffsetDateTime.now().toString()));
        } catch (IOException e) {
            PluginLoggerUtil.error(LOG_MODULE, I18nService.tr("写入配置结构版本标记失败: {}", dataFolder.resolve(ConfigSchemaMarker.FILE_NAME)), e);
        }
    }
}
