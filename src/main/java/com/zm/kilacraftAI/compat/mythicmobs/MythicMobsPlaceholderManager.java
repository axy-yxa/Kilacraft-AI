package com.zm.kilacraftAI.compat.mythicmobs;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.compat.mythicmobs.placeholders.all.AIAnswerPlaceholder;
import com.zm.kilacraftAI.i18n.I18nService;
import io.lumine.mythic.core.utils.annotations.MythicPlaceholder;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

/**
 * MythicMobs 占位符管理器
 *
 * @author Zm_Mmm
 * @since 2026-03-27
 */
public class MythicMobsPlaceholderManager {

    private final KilacraftAI plugin;
    private boolean registered = false;

    public MythicMobsPlaceholderManager(KilacraftAI plugin) {
        this.plugin = plugin;
    }

    /**
     * 注册所有自定义占位符
     *
     * <p>必须在 MythicMobs 解析技能与物品配置之前登记完：MythicMobs 分词时会把占位符的查找结果
     * （包括「没找到」）缓存起来，之后才登记的占位符要等 /mm reload 清掉缓存才会被识别，
     * 表现为占位符原文被直接发进聊天栏。加载顺序由 plugin.yml 的 loadbefore 保证。</p>
     */
    public void registerPlaceholders() {
        if (registered) {
            PluginLoggerUtil.warn("MythicMobs", I18nService.tr("占位符已经注册过了"));
            return;
        }

        try {
            Plugin mythicMobs = Bukkit.getPluginManager().getPlugin("MythicMobs");
            // 尚未启用时也要登记：此时它的 onLoad 已执行、占位符管理器已就绪。拿不到实例说明它不会启用；
            // 未安装时不能碰它的类（否则 NoClassDefFoundError）
            var mythicApi = mythicMobs == null ? null : io.lumine.mythic.bukkit.MythicBukkit.inst();
            if (mythicApi == null) {
                PluginLoggerUtil.warn("MythicMobs", I18nService.tr("MythicMobs 未启用，跳过占位符注册"));
                return;
            }

            // 获取 PlaceholderManager
            var placeholderManager = mythicApi.getPlaceholderManager();
            if (placeholderManager == null) {
                throw new RuntimeException(I18nService.tr("无法获取 PlaceholderManager"));
            }

            // 重要：对于 GenericPlaceholder，必须传入注解以便 MythicMobs 正确初始化
            MythicPlaceholder annotation = AIAnswerPlaceholder.class.getAnnotation(MythicPlaceholder.class);
            placeholderManager.register(AIAnswerPlaceholder.class, annotation);

            registered = true;
            PluginLoggerUtil.info("MythicMobs", I18nService.tr("已加载 MythicMobs 占位符"));
            if (mythicMobs.isEnabled()) {
                PluginLoggerUtil.warn("MythicMobs", I18nService.tr("MythicMobs 已加载完配置，ai.answer 占位符要执行 /mm reload 后才生效"));
            }
        } catch (Exception e) {
            PluginLoggerUtil.error("MythicMobs", I18nService.tr("占位符注册失败: {}", e.getMessage()), e);
        }
    }
}
