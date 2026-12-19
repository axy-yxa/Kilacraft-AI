package com.zm.kilacraftAI.handler.impl;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.enums.OutputChannelEnum;
import com.zm.kilacraftAI.common.enums.OutputScenarioEnum;
import com.zm.kilacraftAI.common.util.MessageUtil;
import com.zm.kilacraftAI.handler.AIResponseHandler;
import com.zm.kilacraftAI.llm.CitationProcessor;
import com.zm.kilacraftAI.llm.ToolActivity;
import com.zm.kilacraftAI.service.mod.ModConnectionManager;
import com.zm.kilacraftAI.service.mod.PlayerOptionManager;

import org.bukkit.entity.Player;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * 玩家 AI 响应处理器（游戏内使用）
 *
 * <p>直接使用 AIResponsePipeline 统一输出，支持配置化载体</p>
 *
 * @author Zm_Mmm
 * @since 2026-03-25
 */
public class PlayerResponseHandler implements AIResponseHandler {

    private final KilacraftAI plugin;
    private final Player player;
    private final OutputScenarioEnum scenario;
    private final Consumer<String> customSendResponse;  // 自定义发送逻辑（如公屏广播）
    private final long sessionId;
    /**
     * 思考内容累积（ResponseEvent 回传用）
     */
    private final StringBuilder reasoningBuffer = new StringBuilder();
    /**
     * 搜索提示只出一次：本次请求第一次出现搜索类工具活动时
     */
    private boolean searchHintShown;
    /**
     * 本次回复引用的来源，由 LLM 层在给出最终文本前写入
     */
    private volatile List<CitationProcessor.Source> sources = List.of();

    public PlayerResponseHandler(KilacraftAI plugin, Player player, OutputScenarioEnum scenario, Consumer<String> customSendResponse, long sessionId) {
        this.plugin = plugin;
        this.player = player;
        this.scenario = scenario;
        this.customSendResponse = customSendResponse;
        this.sessionId = sessionId;

        // 注意：流式占位符已在 AIRequestHandler.handleNormalAIRequest() 中提前显示
        // 这里不再调用 startGeneration()，避免重复显示
    }

    @Override
    public UUID getPlayerId() {
        return player.getUniqueId();
    }

    @Override
    public long getSessionId() {
        return sessionId;
    }

    @Override
    public String getPlayerName() {
        return player.getName();
    }

    @Override
    public void showResponse(String response) {
        // 如果有自定义发送逻辑（如公屏广播），使用它。带来源的回复（原生联网搜索）例外：
        // 自定义发送逻辑不带来源，而来源要跟着最终文本一起交给输出管线（面板的 STREAM_END 附带来源），
        // 所以下面按默认逻辑输出——两条路径的路由结果相同
        if (customSendResponse != null && sources.isEmpty()) {
            customSendResponse.accept(response);
            return;
        }

        // 默认逻辑：流式模式（Mod 玩家主动对话恒流式，被动推送走原生）：通过管线完成流式输出
        if (plugin.getResponsePipeline().streamActiveFor(player, scenario)) {
            plugin.getResponsePipeline().completeStream(player, response, scenario, sessionId, sources);
        } else {
            // 非流式模式：使用统一响应管线（普通对话场景）
            plugin.getResponsePipeline().send(player, response, scenario, sessionId, sources);
        }
    }

    @Override
    public void showStreamChunk(String chunk, String currentMessage) {
        OutputChannelEnum channel = plugin.getResponsePipeline().getChannelForScenario(scenario);
        plugin.getResponsePipeline().updateStream(player, chunk, currentMessage, channel, sessionId);
    }

    @Override
    public void showReasoningChunk(String delta, String currentReasoning) {
        // 思考内容累积（ResponseEvent 回传用；Mod 协议转发由 ModLifecycleListener 钩子统一处理）
        reasoningBuffer.append(delta);
    }

    /**
     * 本次请求累积的思考内容（生命周期 ResponseEvent 回传）。
     */
    public String getReasoning() {
        return reasoningBuffer.length() > 0 ? reasoningBuffer.toString() : null;
    }

    @Override
    public void showReasoningEnd() {
        // Mod 协议转发已由 ModLifecycleListener 钩子统一处理
    }

    @Override
    public void handleError(String errorMessage) {
        // 取消流式生成状态（被动推送场景不走流式）
        if (plugin.getResponsePipeline().streamActiveFor(player, scenario)) {
            plugin.getResponsePipeline().cancelStream(player, sessionId);
        }
        // 错误消息使用 ERROR 场景配置
        plugin.getResponsePipeline().sendError(player, errorMessage);
    }

    @Override
    public boolean isStreamOutputEnabled() {
        // Mod 玩家主动对话恒流式（走专用 STREAM_CHUNK 通道，不碰聊天框）；
        // 被动推送（GREETING 等）走原生——按全局配置
        return plugin.getResponsePipeline().streamActiveFor(player, scenario);
    }

    @Override
    public boolean allowsServerTools() {
        // Mod 玩家的「联网搜索」开关同时管原生联网搜索：玩家在界面上关了，模型就不该再搜。
        // 没装 Mod 的玩家没有这个开关，恒允许
        ModConnectionManager mod = plugin.getModConnectionManager();
        PlayerOptionManager options = plugin.getPlayerOptionManager();
        return mod == null || !mod.isModReady(player.getUniqueId())
                || options == null || options.isWebSearchEnabled(player.getUniqueId());
    }

    @Override
    public void showToolActivity(ToolActivity activity) {
        String searchingMessage = MessageUtil.getSearchingMessage();
        // 文案留空则不提示
        if (searchHintShown || !activity.started() || !activity.isSearch() || searchingMessage == null || searchingMessage.isBlank()) {
            return;
        }
        searchHintShown = true;
        MessageUtil.sendThinkingMessage(player, sessionId, MessageUtil.getAIPrefix() + searchingMessage);
    }

    @Override
    public void showSources(List<CitationProcessor.Source> sources) {
        this.sources = List.copyOf(sources);
    }

    /**
     * 本次回复引用的来源（LLM 层给出最终文本之前可用）
     *
     * @return 来源列表，没有引用时为空
     */
    public List<CitationProcessor.Source> getSources() {
        return sources;
    }
}
