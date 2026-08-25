package com.zm.kilacraftAI.handler.impl;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.enums.OutputChannelEnum;
import com.zm.kilacraftAI.common.enums.OutputScenarioEnum;
import com.zm.kilacraftAI.handler.AIResponseHandler;
import org.bukkit.entity.Player;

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
        // 如果有自定义发送逻辑（如公屏广播），使用它
        if (customSendResponse != null) {
            customSendResponse.accept(response);
            return;
        }

        // 默认逻辑：流式模式（Mod 玩家主动对话恒流式，被动推送走原生）：通过管线完成流式输出
        if (plugin.getResponsePipeline().streamActiveFor(player, scenario)) {
            plugin.getResponsePipeline().completeStream(player, response, scenario, sessionId);
        } else {
            // 非流式模式：使用统一响应管线（普通对话场景）
            plugin.getResponsePipeline().send(player, response, scenario, sessionId);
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
}
