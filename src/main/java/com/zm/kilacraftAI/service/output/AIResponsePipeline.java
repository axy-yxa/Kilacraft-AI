package com.zm.kilacraftAI.service.output;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.enums.OutputChannelEnum;
import com.zm.kilacraftAI.common.enums.OutputScenarioEnum;
import com.zm.kilacraftAI.common.util.MessageUtil;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.llm.CitationProcessor;
import com.zm.kilacraftAI.config.OutputConfigManager;
import com.zm.kilacraftAI.service.mod.ModChannelHandler;
import lombok.Getter;
import org.bukkit.entity.Player;

import java.util.List;

/**
 * AI 响应输出管线
 * <p>
 * 统一所有 AI 回复的输出入口：Mod 通道分流、载体路由、流式输出与音效副作用。
 *
 * @author Zm_Mmm
 * @since 2026-04-15
 */
public class AIResponsePipeline {

    private final KilacraftAI plugin;
    private final OutputConfigManager config;
    private final StreamOutputManager streamOutputManager;
    private final SoundEffectManager soundEffectManager;
    /**
     * 消息分发器
     */
    @Getter
    private final MessageDispatcher dispatcher;

    public AIResponsePipeline(KilacraftAI plugin) {
        this.plugin = plugin;
        this.config = plugin.getConfigManager().getOutputConfigManager();
        this.dispatcher = new MessageDispatcher(plugin);
        this.streamOutputManager = plugin.getStreamOutputManager();
        this.soundEffectManager = plugin.getSoundEffectManager();
    }

    /**
     * 发送 AI 响应到玩家（统一入口）
     *
     * @param player     目标玩家
     * @param rawMessage 原始消息（未格式化，可能包含 Markdown）
     * @param scenario   输出场景（用于场景级载体配置）
     */
    public void send(Player player, String rawMessage, OutputScenarioEnum scenario, long sessionId) {
        send(player, rawMessage, scenario, sessionId, List.of());
    }

    /**
     * 发送 AI 响应到玩家，带上本次回复引用的来源（原生联网搜索；仅 Mod 面板的 STREAM_END 会用到）
     */
    public void send(Player player, String rawMessage, OutputScenarioEnum scenario, long sessionId, List<CitationProcessor.Source> sources) {
        if (player == null || rawMessage == null) {
            return;
        }

        // 统一打印DEBUG日志（所有场景的最终回复都从这里输出）
        PluginLoggerUtil.debug("AI响应", "{} 收到AI回复 [{}]：{}", player.getName(), scenario.name(), rawMessage);

        if (soundEffectManager != null) {
            soundEffectManager.playResponseSound(player);
        }

        // Mod 通道分流：玩家主动对话进 Mod，被动推送走原生（判定标准见 shouldRouteToMod）
        if (shouldRouteToMod(player, scenario)) {
            plugin.getModChannelHandler().sendStreamMessage(player, rawMessage, scenario, sessionId, sources);
            return;
        }

        FormattedMessage formatted = formatMessage(rawMessage, true);
        OutputChannelEnum channel = resolveChannel(scenario);
        dispatcher.dispatch(player, formatted, channel);
    }

    /**
     * 发送错误消息到玩家
     *
     * @param player       目标玩家
     * @param errorMessage 错误消息（已格式化）
     */
    public void sendError(Player player, String errorMessage) {
        if (player == null || errorMessage == null) {
            return;
        }

        if (modReady(player)) {
            plugin.getModChannelHandler().sendError(player, errorMessage);
            return;
        }

        OutputChannelEnum channel = resolveChannel(OutputScenarioEnum.ERROR);
        dispatcher.dispatch(player, errorMessage, channel);
    }

    /**
     * 发送思考消息到玩家
     *
     * <p>思考消息的载体由 config.yml 中的 thinking_channel 配置决定，</p>
     * <p>不使用场景级配置，而是直接使用指定的载体。</p>
     *
     * @param player  目标玩家
     * @param message 思考消息（已格式化）
     * @param channel 输出载体（由调用方传入配置值）
     */
    public void sendThinking(Player player, String message, OutputChannelEnum channel) {
        if (player == null || message == null) {
            return;
        }
        dispatcher.dispatch(player, message, channel);
    }

    /**
     * 启动流式输出。在 LLM 请求开始时调用，设置 GENERATING 状态。
     *
     * @param player  目标玩家
     * @param channel 输出载体（由调用方传入场景配置）
     * @param silent  是否静默启动（不显示占位符，仅初始化状态机）
     */
    public void startStream(Player player, OutputChannelEnum channel, boolean silent, long sessionId) {
        if (player == null) {
            return;
        }
        // Mod 通道分流：Mod 玩家恒流式（独立于全局 stream.enabled），直接发 STREAM_START
        if (modReady(player)) {
            plugin.getModChannelHandler().sendStreamStart(player, sessionId, OutputScenarioEnum.NORMAL_CHAT);
            return;
        }
        if (!config.isStreamEnabled()) {
            return;
        }
        streamOutputManager.startGeneration(player, sessionId, channel, silent);
    }

    /**
     * 更新流式输出内容
     *
     * <p>LLM 流式响应中，每收到一个 chunk 调用一次</p>
     *
     * @param player         目标玩家
     * @param chunk          当前片段
     * @param currentMessage 累积的完整消息
     * @param channel        输出载体（由调用方传入场景配置）
     */
    public void updateStream(Player player, String chunk, String currentMessage, OutputChannelEnum channel, long sessionId) {
        if (player == null) {
            return;
        }
        // Mod 通道分流：发原始 Markdown 增量，不走原生状态机
        if (modReady(player)) {
            plugin.getModChannelHandler().sendStreamChunk(player, sessionId, chunk);
            return;
        }
        if (!config.isStreamEnabled()) {
            return;
        }
        streamOutputManager.updateStreamChunk(player, sessionId, chunk, currentMessage, channel);
    }

    /**
     * 完成流式输出
     *
     * <p>LLM 响应完成后调用，设置 COMPLETED 状态并发送最终消息</p>
     * <p>流式输出完成时，最终载体更新统一由 StreamOutputManager 在主线程执行，</p>
     * <p>不通过 send() 二次操作载体，避免竞态覆盖和闪烁</p>
     *
     * @param player       目标玩家
     * @param finalMessage 最终完整消息（原始文本，未格式化）
     * @param scenario     输出场景（用于场景级载体配置）
     */
    public void completeStream(Player player, String finalMessage, OutputScenarioEnum scenario, long sessionId) {
        completeStream(player, finalMessage, scenario, sessionId, List.of());
    }

    /**
     * 完成流式输出，带上本次回复引用的来源（原生联网搜索；仅 Mod 面板的 STREAM_END 会用到）
     */
    public void completeStream(Player player, String finalMessage, OutputScenarioEnum scenario, long sessionId, List<CitationProcessor.Source> sources) {
        if (player == null) {
            return;
        }

        // Mod 通道分流：发完整原始 Markdown 作为 STREAM_END，不走原生状态机
        if (modReady(player)) {
            plugin.getModChannelHandler().sendStreamMessage(player, finalMessage, scenario, sessionId, sources);
            PluginLoggerUtil.debug("AI响应", "{} 收到AI回复 [{}]：{}", player.getName(), scenario.name(), finalMessage);
            if (soundEffectManager != null) {
                soundEffectManager.playResponseSound(player);
            }
            return;
        }

        if (!config.isStreamEnabled()) {
            return;
        }

        OutputChannelEnum channel = resolveChannel(scenario);
        // 格式化（带前缀）
        FormattedMessage formatted = formatMessage(finalMessage, true);

        // 所有载体操作统一在 StreamOutputManager 内部主线程执行，只操作一次
        streamOutputManager.completeGeneration(player, sessionId, formatted, channel);

        PluginLoggerUtil.debug("AI响应", "{} 收到AI回复 [{}]：{}", player.getName(), scenario.name(), finalMessage);
        if (soundEffectManager != null) {
            soundEffectManager.playResponseSound(player);
        }
    }

    /**
     * 取消流式输出（异常场景）
     *
     * @param player 目标玩家
     */
    public void cancelStream(Player player, long sessionId) {
        if (player == null) {
            return;
        }
        if (modReady(player)) {
            plugin.getModChannelHandler().sendStreamCancel(player, sessionId, "cancelled");
            return;
        }
        if (!config.isStreamEnabled()) {
            return;
        }
        streamOutputManager.cancelGeneration(player, sessionId);
    }

    /**
     * 获取场景对应的输出载体
     *
     * @param scenario 输出场景
     * @return 载体类型
     */
    public OutputChannelEnum getChannelForScenario(OutputScenarioEnum scenario) {
        return config.getChannelForScenario(scenario);
    }

    /**
     * 公屏广播（关键词触发 public_reply=true 时使用）
     *
     * <p>强制使用 CHAT 载体，因为其他载体（BOSSBAR/SIDEBAR/TITLE/ACTIONBAR）都是玩家私有的，会互相覆盖</p>
     *
     * @param rawMessage    原始消息
     * @param excludePlayer 要排除的玩家（触发者，当场景载体为CHAT时需要排除避免重复）
     */
    public void broadcast(String rawMessage, Player excludePlayer) {
        if (rawMessage == null) {
            return;
        }

        FormattedMessage formatted = formatMessage(rawMessage, true);

        OutputChannelEnum channel = OutputChannelEnum.CHAT;

        for (Player onlinePlayer : plugin.getServer().getOnlinePlayers()) {
            // 跳过触发者避免重复
            if (onlinePlayer.equals(excludePlayer)) {
                continue;
            }
            // 公屏广播走原生聊天框，不进 Mod 私人对话界面
            dispatcher.dispatch(onlinePlayer, formatted, channel);
        }
    }

    /**
     * 格式化消息
     *
     * @param rawMessage  原始消息
     * @param applyPrefix 是否应用 AI 前缀
     * @return 格式化后的消息（两种形态都带前缀；聊天栏用保留链接的形态，其余载体用只留标题的形态）
     */
    private FormattedMessage formatMessage(String rawMessage, boolean applyPrefix) {
        FormattedMessage result = MessageUtil.formatMarkdown(rawMessage);
        if (applyPrefix) {
            String prefix = MessageUtil.getAIPrefix();
            result = new FormattedMessage(prefix + result.plain(), prefix + result.withLinks());
        }
        return result;
    }

    /**
     * 解析输出载体
     *
     * <p>路由逻辑：</p>
     * <ol>
     *   <li>优先使用场景级配置（scenarios.xxx）</li>
     *   <li>场景未配置时回退到全局默认（default_channel）</li>
     * </ol>
     *
     * @param scenario 输出场景
     * @return 输出载体
     */
    private OutputChannelEnum resolveChannel(OutputScenarioEnum scenario) {
        return config.getChannelForScenario(scenario);
    }

    /**
     * 判断玩家是否已安装 Mod 且握手成功——输出分流的唯一判断点。
     * Mod 桥接层未初始化时（如 reload 中途）安全返回 false，降级原生载体。
     */
    private boolean modReady(Player player) {
        ModChannelHandler handler = plugin.getModChannelHandler();
        return handler != null && plugin.getModConnectionManager() != null && plugin.getModConnectionManager().isModReady(player.getUniqueId());
    }

    /**
     * 该玩家是否应走流式输出路径。Mod 玩家恒为流式（独立于全局 {@code stream.enabled}），
     * 非 Mod 玩家遵循全局配置。
     *
     * <p>解耦动机：全局 {@code stream.enabled} 同时影响 Mod 玩家与非 Mod 玩家——非 Mod 玩家在
     * CHAT 载体下开流式会刷屏（每个 chunk 追加一条聊天消息），服主通常关闭。但 Mod 玩家的
     * 流式走专用通道（STREAM_CHUNK），不碰聊天框，理应始终享受逐字效果。本方法把两者解耦：
     * 服主保持 {@code stream.enabled=false} 保护非 Mod 玩家，Mod 玩家照常流式。</p>
     *
     * <p><b>不带 scenario 的重载仅用于无场景上下文处</b>（如 UtilitySkill）。有 scenario 的
     * 调用方应优先用 {@link #streamActiveFor(Player, OutputScenarioEnum)}，它会经
     * {@link #shouldRouteToMod} 拦截被动推送场景。</p>
     */
    public boolean streamActiveFor(Player player) {
        return modReady(player) || config.isStreamEnabled();
    }

    /**
     * 场景感知的流式判定：玩家主动对话场景（{@link OutputScenarioEnum#isPlayerInitiated()}）
     * 的 Mod 玩家恒流式；被动推送场景或非 Mod 玩家看全局配置。
     * 供 PlayerResponseHandler / LLMOutputCoordinator 等通用 handler 在有 scenario 上下文时使用。
     */
    public boolean streamActiveFor(Player player, OutputScenarioEnum scenario) {
        return shouldRouteToMod(player, scenario) || config.isStreamEnabled();
    }

    /**
     * 该输出是否应路由到 Mod 通道。两个条件都满足才进 Mod：
     * <ol>
     *   <li>玩家装了 Mod 且握手成功</li>
     *   <li>场景为玩家主动对话（{@link OutputScenarioEnum#isPlayerInitiated()}）——写内存历史的才进 Mod</li>
     * </ol>
     * <p>判定标准：写对话历史的进 Mod（Mod 窗口历史来自内存，不写内存的进 Mod 也加载不到，
     * 反而让原生聊天框失去该消息），不写的走原生。场景归类集中在
     * {@link OutputScenarioEnum#isPlayerInitiated()}，新增场景在此一处声明即可。</p>
     */
    private boolean shouldRouteToMod(Player player, OutputScenarioEnum scenario) {
        return modReady(player) && scenario.isPlayerInitiated();
    }

    /**
     * 清理资源（插件卸载时调用）
     */
    public void cleanup() {
        dispatcher.getBossBarManager().cleanup();
        dispatcher.getScoreboardManager().cleanup();
    }
}
