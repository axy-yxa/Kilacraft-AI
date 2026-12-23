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
import java.util.List;

/**
 * 配置树结构版本检查，只在 {@code onEnable} 最早处运行，早于任何 Manager 读取配置。
 *
 * <p>行为由数据目录里的 {@value ConfigSchemaMarker#FILE_NAME} 决定：</p>
 * <ul>
 *   <li>没有标记也没有功能配置：全新初始化，按安装包默认语言生成，最后写标记，不碰已有归档；</li>
 *   <li>没有标记但已有配置：功能配置带内嵌 {@code _en} 字段的是旧版安装，按 {@link #LEGACY_SCHEMA} 升级；
 *       不带的是当前布局（服主删掉了标记），走同一条归档重建流程，但只重新生成功能配置并回填连接设置，
 *       数据目录里的稀疏覆盖与命令文档不动；</li>
 *   <li>标记低于当前版本：升级——归档整树、重建、回填、校验、切换，最后写标记；</li>
 *   <li>标记等于当前版本：缺少的生成文件按需补齐——部分缺失用标记记录的生成语言（标记缺该字段才用 JAR 默认），
 *       全部缺失（换语言时删除功能配置）按安装包默认语言重新生成并改写标记；若此时重建日志还在，
 *       说明上次在写标记之后、删日志之前中断，升级其实已经完成，清掉日志即可；</li>
 *   <li>标记高于当前版本：降级，只告警，不改动任何文件。</li>
 * </ul>
 *
 * <p>必须在语言引导之后调用，升级过程的日志才是服务器的语言；启动提示经 {@link #report} 在各 Manager
 * 就绪之后打印。服主手工删除标记文件是官方的「强制重新生成功能配置」手段：先归档、连接与密钥设置自动带回。</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-21
 */
public final class ConfigSchemaMigration {

    /**
     * 没有标记文件的旧安装所属的 schema 版本
     */
    public static final int LEGACY_SCHEMA = ConfigRebuilder.LEGACY_SCHEMA;
    private static final String LOG_MODULE = "配置升级";
    private static final String BANNER_RULE = "================================================================";

    /**
     * 启动检查的结果，供启动提示使用
     *
     * @param upgraded      本次启动完成了归档重建
     * @param regenerated   本次是同一结构内重新生成功能配置（数据目录没有标记但已是当前布局），不是跨版本升级
     * @param archiveReused 沿用了上次中断时留下的归档
     * @param archive       归档目录
     * @param notes         各回填组件给出的说明行（已是服务器语言）
     */
    public record Outcome(boolean upgraded, boolean regenerated, boolean archiveReused, Path archive, List<String> notes) {
        static final Outcome NONE = new Outcome(false, false, false, null, List.of());
    }

    private ConfigSchemaMigration() {
    }

    /**
     * 按数据目录的标记生成或升级配置。必须在语言引导之后、各 Manager 构造之前调用
     */
    public static Outcome prepare(KilacraftAI plugin) {
        ClassLoader loader = plugin.getClass().getClassLoader();
        return prepare(loader, plugin.getDataFolder().toPath(), plugin.getDescription().getVersion(), List.of(new CarryOver(loader), new PersonalityConverter(loader)));
    }

    static Outcome prepare(ClassLoader loader, Path dataFolder, String pluginVersion, List<ConfigRebuilder.Contribution> contributions) {
        ConfigSchemaMarker.Marker marker = ConfigSchemaMarker.read(dataFolder);
        if (marker == null) {
            if (Files.isRegularFile(dataFolder.resolve(ConfigSchemaMarker.FILE_NAME))) {
                // 标记由插件原子写入，正常不会损坏；出现了一般是被手工改过或被外部工具截断
                PluginLoggerUtil.warn(LOG_MODULE, I18nService.tr("配置结构版本标记 {} 无法解析，按不存在处理"), dataFolder.resolve(ConfigSchemaMarker.FILE_NAME));
            }
            if (!hasFunctionalConfig(dataFolder)) {
                new FunctionalConfigFiles(loader).generate(dataFolder, LanguageRegistry.current(), true);
                writeMarker(dataFolder, pluginVersion);
                return Outcome.NONE;
            }
            if (ConfigRebuilder.isLegacyLayout(dataFolder)) {
                PluginLoggerUtil.info(LOG_MODULE, I18nService.tr("数据目录没有 {}，功能配置带内嵌语言字段：按旧版安装升级"), ConfigSchemaMarker.FILE_NAME);
                return upgrade(loader, dataFolder, pluginVersion, LEGACY_SCHEMA, null, contributions);
            }
            PluginLoggerUtil.info(LOG_MODULE, I18nService.tr("数据目录没有 {}，功能配置已是当前布局：重新生成功能配置，稀疏覆盖不动"), ConfigSchemaMarker.FILE_NAME);
            return upgrade(loader, dataFolder, pluginVersion, ConfigSchemaMarker.CURRENT_SCHEMA, null, contributions);
        }
        if (marker.schema() > ConfigSchemaMarker.CURRENT_SCHEMA) {
            PluginLoggerUtil.warn(LOG_MODULE, "配置结构版本为 {}，当前插件支持 {}，本次启动未改动任何文件", marker.schema(), ConfigSchemaMarker.CURRENT_SCHEMA);
            return Outcome.NONE;
        }
        if (marker.schema() == ConfigSchemaMarker.CURRENT_SCHEMA) {
            finishCompletedUpgrade(dataFolder);
            if (!hasFunctionalConfig(dataFolder)) {
                // 全部功能配置都不在了：换语言或手工删除后的重新生成，按安装包默认语言（引导时已配置的当前语言）补齐，
                // 并把标记的生成语言改写为新语言；部分缺失才用标记记录的生成语言补齐
                new FunctionalConfigFiles(loader).generate(dataFolder, LanguageRegistry.current(), true);
                writeMarker(dataFolder, pluginVersion);
                return Outcome.NONE;
            }
            LanguageProfile generated = marker.language().isBlank() ? LanguageRegistry.current() : LanguageRegistry.of(marker.language());
            new FunctionalConfigFiles(loader).generate(dataFolder, generated, true);
            return Outcome.NONE;
        }
        return upgrade(loader, dataFolder, pluginVersion, marker.schema(), marker.plugin(), contributions);
    }

    private static Outcome upgrade(ClassLoader loader, Path dataFolder, String pluginVersion, int fromSchema, String oldPluginVersion, List<ConfigRebuilder.Contribution> contributions) {
        try {
            ConfigRebuilder.Outcome outcome = new ConfigRebuilder(loader, dataFolder, pluginVersion).upgrade(fromSchema, oldPluginVersion, contributions);
            if (outcome.regenerated()) {
                PluginLoggerUtil.info(LOG_MODULE, I18nService.tr("功能配置已重新生成（结构版本 v{}）：原文件归档在 {}"), ConfigSchemaMarker.CURRENT_SCHEMA, outcome.archive());
            } else {
                PluginLoggerUtil.info(LOG_MODULE, "配置已升级到结构版本 v{}：旧配置归档在 {}", ConfigSchemaMarker.CURRENT_SCHEMA, outcome.archive());
            }
            return new Outcome(true, outcome.regenerated(), outcome.reusedArchive(), outcome.archive(), outcome.notes());
        } catch (IOException | RuntimeException e) {
            // 归档、staging 阶段失败时活跃配置未被改动；切换阶段失败时下次启动凭重建日志续做
            PluginLoggerUtil.error(LOG_MODULE, I18nService.tr("配置升级未完成，已中止；排查后重启会从归档处继续"), e);
            return Outcome.NONE;
        }
    }

    /**
     * 标记已是当前版本但重建日志还在：上次在写标记之后、删日志之前中断，升级其实已经完成
     */
    private static void finishCompletedUpgrade(Path dataFolder) {
        if (ConfigRebuildJournal.read(dataFolder) == null) {
            return;
        }
        try {
            ConfigRebuildJournal.delete(dataFolder);
            ConfigArchiver.deleteRecursively(dataFolder.resolve(ConfigArchiver.ROOT).resolve(ConfigRebuilder.STAGING));
            PluginLoggerUtil.info(LOG_MODULE, "上次配置升级已完成，已清理残留的重建日志");
        } catch (IOException e) {
            PluginLoggerUtil.warn(LOG_MODULE, I18nService.tr("清理残留的重建日志失败: {}"), e.getMessage());
        }
    }

    private static boolean hasFunctionalConfig(Path dataFolder) {
        return FunctionalConfigFiles.FILES.stream().anyMatch(file -> Files.exists(dataFolder.resolve(file)));
    }

    private static void writeMarker(Path dataFolder, String pluginVersion) {
        try {
            ConfigSchemaMarker.write(dataFolder, new ConfigSchemaMarker.Marker(ConfigSchemaMarker.CURRENT_SCHEMA, pluginVersion, LanguageRegistry.current().code(), OffsetDateTime.now().toString()));
        } catch (IOException e) {
            PluginLoggerUtil.error(LOG_MODULE, I18nService.tr("写入配置结构版本标记失败: {}", dataFolder.resolve(ConfigSchemaMarker.FILE_NAME)), e);
        }
    }

    /**
     * 启动提示：归档重建完成后各 Manager 已就绪，此时才打印归档位置与回填说明。没有升级或重新生成时什么都不打印
     */
    public static void report(Outcome outcome) {
        if (!outcome.upgraded()) {
            return;
        }
        if (outcome.regenerated()) {
            PluginLoggerUtil.info(LOG_MODULE, "==================== Kilacraft-AI 配置重新生成 ====================");
            PluginLoggerUtil.info(LOG_MODULE, I18nService.tr("本次只重新生成了功能配置；数据目录里的稀疏覆盖（language.yml、personalities.yml、skills/ 下自写的文件）与 commands.md 未改动"));
            PluginLoggerUtil.info(LOG_MODULE, "原功能配置已归档到: {}", outcome.archive());
        } else {
            PluginLoggerUtil.info(LOG_MODULE, "==================== Kilacraft-AI 配置升级 ====================");
            PluginLoggerUtil.info(LOG_MODULE, "旧配置已归档到: {}", outcome.archive());
        }
        if (outcome.archiveReused()) {
            PluginLoggerUtil.info(LOG_MODULE, "（沿用上次中断时留下的归档，未重新备份）");
        }
        PluginLoggerUtil.info(LOG_MODULE, "归档是升级前配置的完整副本；下面没有列出的修改，需要从归档复制回数据目录的同一位置");
        for (String note : outcome.notes()) {
            PluginLoggerUtil.info(LOG_MODULE, note);
        }
        PluginLoggerUtil.info(LOG_MODULE, BANNER_RULE);
    }
}
