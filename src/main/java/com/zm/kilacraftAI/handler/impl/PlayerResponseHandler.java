package com.zm.kilacraftAI.handler.impl;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.enums.OutputChannelEnum;
import com.zm.kilacraftAI.common.enums.OutputScenarioEnum;
import com.zm.kilacraftAI.common.util.MessageUtil;
import com.zm.kilacraftAI.handler.AIResponseHandler;
import com.zm.kilacraftAI.llm.CitationProcessor;
import com.zm.kilacraftAI.llm.ToolActivity;
import java.util.List;
import java.util.function.Consumer;

import org.bukkit.entity.Player;

import java.util.UUID;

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
    /**
     * 搜索提示只出一次：本次请求第一次出现搜索类工具活动时
     */
    private boolean searchHintShown;
    /**
     * 本次回复引用的来源，由 LLM 层在给出最终文本前写入
     */
    private volatile List<CitationProcessor.Source> sources = List.of();

    public PlayerResponseHandler(KilacraftAI plugin, Player player, OutputScenarioEnum scenario, Consumer<String> customSendResponse) {
        this.plugin = plugin;
        this.player = player;
        this.scenario = scenario;
        this.customSendResponse = customSendResponse;

        // 注意：流式占位符已在 AIRequestHandler.handleNormalAIRequest() 中提前显示
        // 这里不再调用 startGeneration()，避免重复显示
    }

    @Override
    public UUID getPlayerId() {
        return player.getUniqueId();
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

        // 默认逻辑：流式模式：通过管线完成流式输出
        if (plugin.getConfigManager().getOutputConfigManager().isStreamEnabled()) {
            plugin.getResponsePipeline().completeStream(player, response, scenario);
        } else {
            // 非流式模式：使用统一响应管线（普通对话场景）
            plugin.getResponsePipeline().send(player, response, scenario);
        }
    }

    @Override
    public void showStreamChunk(String chunk, String currentMessage) {
        OutputChannelEnum channel = plugin.getResponsePipeline().getChannelForScenario(scenario);
        plugin.getResponsePipeline().updateStream(player, chunk, currentMessage, channel);
    }

    @Override
    public void handleError(String errorMessage) {
        // 取消流式生成状态（通过管线）
        if (plugin.getConfigManager().getOutputConfigManager().isStreamEnabled()) {
            plugin.getResponsePipeline().cancelStream(player);
        }
        // 错误消息使用 ERROR 场景配置
        plugin.getResponsePipeline().sendError(player, errorMessage);
    }

    @Override
    public boolean isStreamOutputEnabled() {
        // 使用 output.stream.enabled 配置
        return plugin.getConfigManager().getOutputConfigManager().isStreamEnabled();
    }

    @Override
    public boolean allowsServerTools() {
        return true;
    }

    @Override
    public void showToolActivity(ToolActivity activity) {
        String searchingMessage = MessageUtil.getSearchingMessage();
        // 文案留空则不提示
        if (searchHintShown || !activity.started() || !activity.isSearch() || searchingMessage == null || searchingMessage.isBlank()) {
            return;
        }
        searchHintShown = true;
        MessageUtil.sendThinkingMessage(player, MessageUtil.getAIPrefix() + searchingMessage);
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
