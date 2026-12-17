package com.zm.kilacraftAI.compat.mythicmobs;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.compat.mythicmobs.placeholders.all.AIAnswerPlaceholder;
import com.zm.kilacraftAI.i18n.I18nService;
import io.lumine.mythic.bukkit.events.MythicPlaceholdersLoadEvent;
import io.lumine.mythic.core.utils.annotations.MythicPlaceholder;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;

/**
 * MythicMobs 占位符注册：经官方事件 {@link MythicPlaceholdersLoadEvent} 登记。
 *
 * <p>MythicMobs 每次加载占位符体系时（开服、{@code /mm reload}、附加组件触发的重载）都会同步触发该事件，
 * 时机在它清空占位符查找缓存之后、解析技能与物品配置之前——这是登记占位符唯一正确的窗口：
 * 它分词时会把「没找到」的占位符也缓存起来，之后才登记的要等下一次重载清掉缓存才会被识别，
 * 表现为占位符原文被直接发进聊天栏。事件携带的是公开接口 {@code PlaceholderManager}。</p>
 *
 * <p>监听器必须在 MythicMobs 启用之前注册，才接得住开服那一次事件——由 {@code plugin.yml} 的
 * {@code loadbefore} 保证。若 MythicMobs 已启用（加载顺序被别的插件改动、或经 {@code /mm reload} 之外的
 * 插件管理器启用），此时它的配置已解析完，补登记后要 {@code /mm reload} 才生效。</p>
 *
 * @author Zm_Mmm
 * @since 2026-03-27
 */
public class MythicMobsPlaceholderManager implements Listener {

    private final KilacraftAI plugin;

    public MythicMobsPlaceholderManager(KilacraftAI plugin) {
        this.plugin = plugin;
    }

    /**
     * 注册监听器；MythicMobs 已启用的情况下直接补登记一次。
     */
    public void registerPlaceholders() {
        // 未安装时不能碰它的类（否则 NoClassDefFoundError）：判空排在任何 io.lumine 引用之前
        org.bukkit.plugin.Plugin mythicMobs = Bukkit.getPluginManager().getPlugin("MythicMobs");
        if (mythicMobs == null) {
            PluginLoggerUtil.info("MythicMobs", I18nService.tr("MythicMobs 未启用，跳过占位符注册"));
            return;
        }

        Bukkit.getPluginManager().registerEvents(this, plugin);

        if (mythicMobs.isEnabled()) {
            // 开服那一次事件已经发过，监听器接不到；直接登记，并提示需要重载清掉负缓存
            io.lumine.mythic.api.skills.placeholders.PlaceholderManager manager =
                    io.lumine.mythic.bukkit.MythicBukkit.inst().getPlaceholderManager();
            if (manager == null) {
                PluginLoggerUtil.error("MythicMobs", I18nService.tr("无法获取 PlaceholderManager"));
                return;
            }
            registerInto(manager);
            PluginLoggerUtil.warn("MythicMobs", I18nService.tr("MythicMobs 已加载完配置，ai.answer 占位符要执行 /mm reload 后才生效"));
        }
        // 未启用时什么都不做：等它的 MythicPlaceholdersLoadEvent
    }

    @EventHandler
    public void onPlaceholdersLoad(MythicPlaceholdersLoadEvent event) {
        registerInto(event.getManager());
    }

    /**
     * 向占位符体系登记 {@code ai.answer}。每次重载 MythicMobs 都会清空登记表并重发事件，重复登记无害。
     */
    private void registerInto(io.lumine.mythic.api.skills.placeholders.PlaceholderManager manager) {
        try {
            // 重要：对于 GenericPlaceholder，必须传入注解以便 MythicMobs 正确初始化
            MythicPlaceholder annotation = AIAnswerPlaceholder.class.getAnnotation(MythicPlaceholder.class);
            manager.register(AIAnswerPlaceholder.class, annotation);
            PluginLoggerUtil.info("MythicMobs", I18nService.tr("已加载 MythicMobs 占位符"));
        } catch (Exception | LinkageError e) {
            PluginLoggerUtil.error("MythicMobs", I18nService.tr("占位符注册失败: {}", e.getMessage()), e);
        }
    }

}
