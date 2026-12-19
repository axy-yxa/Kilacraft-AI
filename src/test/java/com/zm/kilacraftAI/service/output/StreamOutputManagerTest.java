package com.zm.kilacraftAI.service.output;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.enums.OutputChannelEnum;
import com.zm.kilacraftAI.compat.folia.FoliaCompat;
import com.zm.kilacraftAI.config.ConfigManager;
import com.zm.kilacraftAI.config.OutputConfigManager;
import com.zm.kilacraftAI.service.output.AIResponsePipeline;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * StreamOutputManager 状态机单元测试（流程驱动 F6）。
 *
 * <p>Tier 3。MockedStatic&lt;FoliaCompat&gt; + Mock Player + 反射调用 sync 方法，验证状态转换。</p>
 *
 * @author Zm_Mmm
 * @since 2026-06-16
 */
class StreamOutputManagerTest {

    private StreamOutputManager manager;
    private KilacraftAI plugin;
    private OutputConfigManager outputConfig;
    private MessageDispatcher dispatcher;
    private MockedStatic<FoliaCompat> foliaMock;
    private MockedStatic<KilacraftAI> kilacraftMock;
    private Player player;
    private UUID playerId;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() throws Exception {
        playerId = UUID.randomUUID();
        player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(playerId);

        // Mock dispatcher chain
        dispatcher = mock(MessageDispatcher.class);
        AIResponsePipeline pipeline = mock(AIResponsePipeline.class);
        when(pipeline.getDispatcher()).thenReturn(dispatcher);

        outputConfig = mock(OutputConfigManager.class);
        when(outputConfig.isStreamEnabled()).thenReturn(true);

        ConfigManager configManager = mock(ConfigManager.class);
        when(configManager.getOutputConfigManager()).thenReturn(outputConfig);

        plugin = mock(KilacraftAI.class);
        when(plugin.getConfigManager()).thenReturn(configManager);
        when(plugin.getResponsePipeline()).thenReturn(pipeline);
        when(plugin.getLogger()).thenReturn(Logger.getGlobal());

        // FoliaCompat: stub isPrimaryThread=true (sync methods called directly)
        foliaMock = mockStatic(FoliaCompat.class);
        foliaMock.when(FoliaCompat::isPrimaryThread).thenReturn(true);
        // runTask executes immediately for test purposes
        foliaMock.when(() -> FoliaCompat.runTask(any(), any(Runnable.class)))
            .thenAnswer(inv -> { ((Runnable) inv.getArgument(1)).run(); return null; });
        foliaMock.when(() -> FoliaCompat.runTaskLater(any(), any(Runnable.class), anyLong()))
            .thenAnswer(inv -> { /* don't auto-run delayed tasks */ ; return null; });

        // KilacraftAI: getInstance() returns our plugin (for MessageUtil etc.)
        kilacraftMock = mockStatic(KilacraftAI.class);
        kilacraftMock.when(KilacraftAI::getInstance).thenReturn(plugin);

        manager = new StreamOutputManager(plugin);

        // Verify stream enabled
        assertTrue(outputConfig.isStreamEnabled(), "stream must be enabled for state machine tests");
    }

    @AfterEach
    void tearDown() {
        if (foliaMock != null) foliaMock.close();
        if (kilacraftMock != null) kilacraftMock.close();
    }

    @SuppressWarnings("unchecked")
    private Map<com.zm.kilacraftAI.service.conversation.SessionKey, StreamOutputManager.GenerationState> states() throws Exception {
        Field f = StreamOutputManager.class.getDeclaredField("playerStates");
        f.setAccessible(true);
        return (Map<com.zm.kilacraftAI.service.conversation.SessionKey, StreamOutputManager.GenerationState>) f.get(manager);
    }

    // ========== 状态机转换 ==========

    @Test
    @DisplayName("startGeneration → IDLE → GENERATING")
    void startSetsGenerating() throws Exception {
        manager.startGeneration(player, 1L, OutputChannelEnum.CHAT, false);
        assertEquals(StreamOutputManager.GenerationState.GENERATING, states().get(new com.zm.kilacraftAI.service.conversation.SessionKey(playerId, 1L)));
        verify(dispatcher).dispatch(any(), anyString(), eq(OutputChannelEnum.CHAT));
    }

    @Test
    @DisplayName("silent 模式 → 状态设为 GENERATING 但不 dispatch 占位符")
    void silentMode() throws Exception {
        manager.startGeneration(player, 1L, OutputChannelEnum.CHAT, true);
        assertEquals(StreamOutputManager.GenerationState.GENERATING, states().get(new com.zm.kilacraftAI.service.conversation.SessionKey(playerId, 1L)));
        verify(dispatcher, never()).dispatch(any(), anyString(), any());
    }

    @Test
    @DisplayName("更新 chunk → 仅在 GENERATING 时接受")
    void chunkOnlyInGenerating() throws Exception {
        // IDLE: chunk 被忽略
        manager.updateStreamChunk(player, 1L, "x", "msg", OutputChannelEnum.CHAT);
        assertNull(states().get(new com.zm.kilacraftAI.service.conversation.SessionKey(playerId, 1L))); // still IDLE

        // GENERATING: chunk 被接受
        states().put(new com.zm.kilacraftAI.service.conversation.SessionKey(playerId, 1L), StreamOutputManager.GenerationState.GENERATING);
        when(player.getUniqueId()).thenReturn(playerId);
        manager.updateStreamChunk(player, 1L, "x", "hello", OutputChannelEnum.CHAT);
        verify(dispatcher).dispatch(any(), contains("hello"), eq(OutputChannelEnum.CHAT));
    }

    @Test
    @DisplayName("COMPLETED 后拒绝残留 chunk（双重检查）")
    void chunkRejectedAfterCompleted() throws Exception {
        states().put(new com.zm.kilacraftAI.service.conversation.SessionKey(playerId, 1L), StreamOutputManager.GenerationState.COMPLETED);
        manager.updateStreamChunk(player, 1L, "x", "stale", OutputChannelEnum.CHAT);
        verify(dispatcher, never()).dispatch(any(), contains("stale"), any());
    }

    @Test
    @DisplayName("completeGeneration → GENERATING → COMPLETED")
    void completeSetsCompleted() throws Exception {
        states().put(new com.zm.kilacraftAI.service.conversation.SessionKey(playerId, 1L), StreamOutputManager.GenerationState.GENERATING);
        manager.completeGeneration(player, 1L, "Final reply", OutputChannelEnum.CHAT);
        assertEquals(StreamOutputManager.GenerationState.COMPLETED, states().get(new com.zm.kilacraftAI.service.conversation.SessionKey(playerId, 1L)));
        verify(dispatcher).dispatch(any(), eq(com.zm.kilacraftAI.service.output.FormattedMessage.plain("Final reply")), eq(OutputChannelEnum.CHAT));
    }

    @Test
    @DisplayName("cancelGeneration → 清除状态（回到 IDLE）")
    void cancelClearsState() throws Exception {
        states().put(new com.zm.kilacraftAI.service.conversation.SessionKey(playerId, 1L), StreamOutputManager.GenerationState.GENERATING);
        manager.cancelGeneration(player, 1L);
        assertNull(states().get(new com.zm.kilacraftAI.service.conversation.SessionKey(playerId, 1L)));
    }

    @Test
    @DisplayName("streamEnabled=false → 所有操作被忽略")
    void streamDisabled() throws Exception {
        when(outputConfig.isStreamEnabled()).thenReturn(false);
        manager.startGeneration(player, 1L, OutputChannelEnum.CHAT, false);
        assertNull(states().get(new com.zm.kilacraftAI.service.conversation.SessionKey(playerId, 1L)));
        verify(dispatcher, never()).dispatch(any(), anyString(), any());
    }

    @Test
    @DisplayName("null player → 所有操作静默返回")
    void nullPlayer() {
        manager.startGeneration(null, 1L, OutputChannelEnum.CHAT, false);
        manager.updateStreamChunk(null, 0L, "x", "msg", OutputChannelEnum.CHAT);
        manager.completeGeneration(null, 0L, "msg", OutputChannelEnum.CHAT);
        manager.cancelGeneration(null, 0L);
        // no NPE = pass
    }
}
