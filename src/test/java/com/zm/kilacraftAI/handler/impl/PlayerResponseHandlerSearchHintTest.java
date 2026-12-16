package com.zm.kilacraftAI.handler.impl;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.enums.OutputChannelEnum;
import com.zm.kilacraftAI.common.enums.OutputScenarioEnum;
import com.zm.kilacraftAI.config.ConfigManager;
import com.zm.kilacraftAI.config.OutputConfigManager;
import com.zm.kilacraftAI.llm.CitationProcessor.Source;
import com.zm.kilacraftAI.llm.ToolActivity;
import com.zm.kilacraftAI.service.output.AIResponsePipeline;
import com.zm.kilacraftAI.service.output.StreamOutputManager;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.List;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 玩家处理器对原生联网搜索的反应：搜索提示只出一次、留空不提示，来源被留存供后续读取。
 *
 * @author Zm_Mmm
 * @since 2026-12-16
 */
class PlayerResponseHandlerSearchHintTest {

    private static final String PREFIX = "§7[Kilacraft-AI] §f";
    private static final String SEARCHING = "🔍 正在联网搜索...";

    private MockedStatic<KilacraftAI> pluginStatic;
    private ConfigManager configManager;
    private OutputConfigManager outputConfig;
    private AIResponsePipeline pipeline;
    private StreamOutputManager streamOutputManager;
    private Player player;
    private PlayerResponseHandler handler;

    @BeforeEach
    void setUp() {
        KilacraftAI plugin = mock(KilacraftAI.class);
        when(plugin.getLogger()).thenReturn(Logger.getLogger("test"));
        configManager = mock(ConfigManager.class);
        outputConfig = mock(OutputConfigManager.class);
        pipeline = mock(AIResponsePipeline.class);
        streamOutputManager = mock(StreamOutputManager.class);
        when(plugin.getConfigManager()).thenReturn(configManager);
        when(plugin.getResponsePipeline()).thenReturn(pipeline);
        when(plugin.getStreamOutputManager()).thenReturn(streamOutputManager);
        when(configManager.getOutputConfigManager()).thenReturn(outputConfig);
        when(configManager.getAiPrefix()).thenReturn(PREFIX);
        when(configManager.getSearchingMessage()).thenReturn(SEARCHING);
        when(outputConfig.getThinkingChannel()).thenReturn(OutputChannelEnum.ACTION_BAR);
        pluginStatic = mockStatic(KilacraftAI.class);
        pluginStatic.when(KilacraftAI::getInstance).thenReturn(plugin);

        player = mock(Player.class);
        when(player.isOnline()).thenReturn(true);
        handler = new PlayerResponseHandler(plugin, player, OutputScenarioEnum.NORMAL_CHAT, null);
    }

    @AfterEach
    void tearDown() {
        pluginStatic.close();
    }

    @Test
    @DisplayName("未开启流式输出时，第一次搜索开始发一行状态消息到思考载体，之后不再重复")
    void nonStreamingHintIsSentOnce() {
        handler.showToolActivity(searchStarted("a"));
        handler.showToolActivity(searchStarted("b"));
        handler.showToolActivity(searchCompleted("b"));

        verify(pipeline, times(1)).sendThinking(player, PREFIX + SEARCHING, OutputChannelEnum.ACTION_BAR);
        verifyNoInteractions(streamOutputManager);
    }

    @Test
    @DisplayName("开启流式输出时改为更新流式占位符")
    void streamingHintUpdatesThePlaceholder() {
        when(outputConfig.isStreamEnabled()).thenReturn(true);

        handler.showToolActivity(searchStarted("a"));

        verifyNoInteractions(pipeline);
        verify(streamOutputManager, times(1)).showStatus(player, PREFIX + SEARCHING, OutputChannelEnum.ACTION_BAR);
    }

    @Test
    @DisplayName("打开网页之类的非搜索活动、以及单独出现的结束事件不触发提示")
    void nonSearchActivitiesDoNotTriggerTheHint() {
        handler.showToolActivity(searchCompleted("a"));
        handler.showToolActivity(new ToolActivity("b", 1, "read_link", "read_link", "https://a.example", true));
        handler.showToolActivity(searchStarted("c"));

        verify(pipeline, times(1)).sendThinking(player, PREFIX + SEARCHING, OutputChannelEnum.ACTION_BAR);
    }

    @Test
    @DisplayName("文案留空时不输出任何提示")
    void blankMessageDisablesTheHint() {
        when(configManager.getSearchingMessage()).thenReturn("  ");

        handler.showToolActivity(searchStarted("a"));

        verifyNoInteractions(pipeline);
        verifyNoInteractions(streamOutputManager);
    }

    @Test
    @DisplayName("玩家对话允许携带服务端工具；来源以不可变副本留存")
    void allowsToolsAndKeepsSources() {
        assertTrue(handler.allowsServerTools());
        assertTrue(handler.getSources().isEmpty());

        handler.showSources(List.of(new Source("A", "https://a.example")));
        assertEquals(List.of(new Source("A", "https://a.example")), handler.getSources());
        assertThrows(UnsupportedOperationException.class, () -> handler.getSources().add(new Source("B", "https://b.example")));
    }

    private static ToolActivity searchStarted(String id) {
        return new ToolActivity(id, 0, "search", "search", "Minecraft 26.4", true);
    }

    private static ToolActivity searchCompleted(String id) {
        return new ToolActivity(id, 0, "", "", "", false);
    }
}
