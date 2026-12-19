package com.zm.kilacraftAI.service.mod;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.enums.CacheCallTypeEnum;
import com.zm.kilacraftAI.skills.framework.lifecycle.CancelCause;
import com.zm.kilacraftAI.skills.framework.lifecycle.LifecycleHookRegistry;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.LlmCallEvents.LlmCallEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.LlmCallEvents.ReasoningEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.LlmCallEvents.ToolCallEvent;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.anyLong;

/**
 * ModLifecycleListener 钩子消费者测试——取消通知 / reasoning 流配对清理。
 *
 * @author Zm_Mmm
 * @since 2026-08-11
 */
class ModLifecycleListenerTest {

    private KilacraftAI plugin;
    private ModChannelHandler handler;
    private ModConnectionManager connectionManager;
    private Player player;
    private ModLifecycleListener listener;
    private MockedStatic<Bukkit> bukkitMock;
    private final UUID playerId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        bukkitMock = mockStatic(Bukkit.class);
        plugin = mock(KilacraftAI.class);
        handler = mock(ModChannelHandler.class);
        connectionManager = mock(ModConnectionManager.class);
        player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(playerId);
        when(player.isOnline()).thenReturn(true);
        when(player.getName()).thenReturn("TestPlayer");
        when(Bukkit.getPlayer(playerId)).thenReturn(player);
        when(plugin.getModChannelHandler()).thenReturn(handler);
        when(plugin.getModConnectionManager()).thenReturn(connectionManager);
        listener = new ModLifecycleListener(plugin);
        var registry = LifecycleHookRegistry.getInstance();
        registry.clearAll();
        registry.registerRequestHook(listener);
        registry.registerLlmHook(listener);
        registry.registerSkillHook(listener);
    }

    @AfterEach
    void tearDown() {
        LifecycleHookRegistry.getInstance().clearAll();
        bukkitMock.close();
    }

    @Test
    @DisplayName("onCancel(STOP)：发 STREAM_CANCEL（协议 v2 无 STATUS）")
    void cancelStopSendsCancel() {
        LifecycleHookRegistry.getInstance().fireCancel(
                new com.zm.kilacraftAI.skills.framework.lifecycle.event.RequestLifecycleEvents.CancelEvent(playerId, 0L, CancelCause.STOP, 1L));
        verify(handler).sendStreamCancel(player, 0L, "stopped");
    }

    @Test
    @DisplayName("onCancel(QUIT)：玩家下线不发 Mod 协议包")
    void cancelQuitDoesNotSend() {
        LifecycleHookRegistry.getInstance().fireCancel(
                new com.zm.kilacraftAI.skills.framework.lifecycle.event.RequestLifecycleEvents.CancelEvent(playerId, 0L, CancelCause.QUIT, 1L));
        verify(handler, never()).sendStreamCancel(any(), anyLong(), anyString());
        verify(handler, never()).sendStagePush(any(), anyLong(), any());
    }

    @Test
    @DisplayName("reasoning 流：首次 chunk 发 START + 带 stage 的 CHUNK，complete 发 END")
    void reasoningLifecycleWithStage() {
        listener.onReasoningChunk(new ReasoningEvent(playerId, 0L, CacheCallTypeEnum.INTENT_PHASE1, "思考", "思考"));
        verify(handler).sendReasoningStart(player, 0L, "INTENT_PHASE1");
        verify(handler).sendReasoningChunk(player, 0L, "思考", "INTENT_PHASE1");

        listener.onReasoningChunk(new ReasoningEvent(playerId, 0L, CacheCallTypeEnum.INTENT_PHASE1, "更多", "思考更多"));
        verify(handler, times(1)).sendReasoningStart(any(), anyLong(), any()); // 不重复发 START

        listener.onLlmCallComplete(new LlmCallEvent(playerId, 0L, CacheCallTypeEnum.INTENT_PHASE1, true, false, "{}", null, 0));
        verify(handler).sendReasoningEnd(player, 0L, "INTENT_PHASE1");
    }

    @Test
    @DisplayName("reasoning 流：取消后 stage 清理（下次调用重新发 START）")
    void cancelClearsReasoningStage() {
        listener.onReasoningChunk(new ReasoningEvent(playerId, 0L, CacheCallTypeEnum.INTENT_PHASE1, "思考", "思考"));
        verify(handler).sendReasoningStart(player, 0L, "INTENT_PHASE1");

        // 取消（LLM complete 不会触发）→ onCancel 清理 reasoningStage
        LifecycleHookRegistry.getInstance().fireCancel(
                new com.zm.kilacraftAI.skills.framework.lifecycle.event.RequestLifecycleEvents.CancelEvent(playerId, 0L, CancelCause.STOP, 1L));

        // 下次调用重新发 START（不因残留旧 stage 而漏发）
        listener.onReasoningChunk(new ReasoningEvent(playerId, 0L, CacheCallTypeEnum.SECONDARY_ANALYSIS, "新思考", "新思考"));
        verify(handler).sendReasoningStart(player, 0L, "SECONDARY_ANALYSIS");
    }

    @Test
    @DisplayName("onStepStart：推 STAGE_PUSH running 段（与 trace skill 段同构）")
    void stepStartPushesRunningStage() {
        listener.onStepStart(new com.zm.kilacraftAI.skills.framework.lifecycle.event.SkillExecutionEvents.StepEvent(
                playerId, 0L, "step_0", "web_search", "query", null, null, null, 0, 0));
        ArgumentCaptor<java.util.List<com.google.gson.JsonObject>> captor =
                ArgumentCaptor.forClass(java.util.List.class);
        verify(handler).sendStagePush(eq(player), eq(0L), captor.capture());
        com.google.gson.JsonObject stage = captor.getValue().get(0);
        assertEquals("skill", stage.get("type").getAsString());
        assertEquals("step_0", stage.get("stepId").getAsString());
        assertEquals("web_search", stage.get("skill").getAsString());
        assertEquals("running", stage.get("status").getAsString());
    }

    @Test
    @DisplayName("onStepComplete：推 STAGE_PUSH 终态段（status 枚举名 + elapsedMs + evidence 透传）")
    void stepCompletePushesFinalStage() {
        listener.onStepComplete(new com.zm.kilacraftAI.skills.framework.lifecycle.event.SkillExecutionEvents.StepEvent(
                playerId, 0L, "step_0", "player_info", "query", com.zm.kilacraftAI.skills.framework.SkillStatus.SUCCESS, "结果",
                "[logs/latest.log:12] ERROR boom", 1, 320));
        ArgumentCaptor<java.util.List<com.google.gson.JsonObject>> captor =
                ArgumentCaptor.forClass(java.util.List.class);
        verify(handler).sendStagePush(eq(player), eq(0L), captor.capture());
        com.google.gson.JsonObject stage = captor.getValue().get(0);
        assertEquals("skill", stage.get("type").getAsString());
        assertEquals("SUCCESS", stage.get("status").getAsString());
        assertEquals(320, stage.get("elapsedMs").getAsLong());
        assertEquals("结果", stage.get("message").getAsString());
        assertEquals("[logs/latest.log:12] ERROR boom", stage.get("evidence").getAsString());
    }

    @Test
    @DisplayName("onVerdictStart/Complete：推 STAGE_PUSH verdict 段（round/mode/reasoning/elapsedMs）")
    void verdictPushStage() {
        listener.onVerdictStart(new com.zm.kilacraftAI.skills.framework.lifecycle.event.RequestLifecycleEvents.VerdictEvent(
                playerId, 0L, 1, 3, null, null));
        listener.onVerdictComplete(new com.zm.kilacraftAI.skills.framework.lifecycle.event.RequestLifecycleEvents.VerdictEvent(
                playerId, 0L, 1, 3, null, new com.zm.kilacraftAI.skills.framework.task.ExecutionVerdict(
                        com.zm.kilacraftAI.skills.framework.task.ExecutionVerdict.VerdictMode.DONE,
                        "理由", java.util.List.of(), java.util.List.of())));
        ArgumentCaptor<java.util.List<com.google.gson.JsonObject>> captor =
                ArgumentCaptor.forClass(java.util.List.class);
        verify(handler).sendStagePush(eq(player), eq(0L), captor.capture());
        com.google.gson.JsonObject stage = captor.getValue().get(0);
        assertEquals("verdict", stage.get("type").getAsString());
        assertEquals("DONE", stage.get("mode").getAsString());
        assertEquals(1, stage.get("round").getAsInt());
        assertEquals("理由", stage.get("reasoning").getAsString());
    }

    @Test
    @DisplayName("原生联网搜索：开始推进行中的技能卡，结束推终态卡，两张同 stepId")
    void nativeSearchPushesRunningThenFinalStage() {
        ArgumentCaptor<java.util.List<com.google.gson.JsonObject>> captor = ArgumentCaptor.forClass(java.util.List.class);
        listener.onToolCall(new ToolCallEvent(playerId, 0L, CacheCallTypeEnum.NORMAL_CHAT, "s1", 0, "search", "search", "词一 · 词二", true));
        verify(handler).sendStagePush(eq(player), eq(0L), captor.capture());
        com.google.gson.JsonObject running = captor.getValue().get(0);
        assertEquals("skill", running.get("type").getAsString());
        assertEquals("native_s1", running.get("stepId").getAsString());
        assertEquals("web_search", running.get("skill").getAsString());
        assertEquals("running", running.get("status").getAsString());
        assertEquals("词一 · 词二", running.get("message").getAsString());
        assertTrue(running.get("native").getAsBoolean());

        listener.onToolCall(new ToolCallEvent(playerId, 0L, CacheCallTypeEnum.NORMAL_CHAT, "s1", 0, "", "", "", false));
        verify(handler, times(2)).sendStagePush(eq(player), eq(0L), captor.capture());
        com.google.gson.JsonObject done = captor.getValue().get(0);
        assertEquals("native_s1", done.get("stepId").getAsString());
        assertEquals("SUCCESS", done.get("status").getAsString());
        assertEquals("词一 · 词二", done.get("message").getAsString());
    }

    @Test
    @DisplayName("模型调用结束时没等到结束事件的搜索：补一张失败卡，面板不留进行中的卡")
    void unfinishedNativeSearchIsClosedOnCallComplete() {
        listener.onToolCall(new ToolCallEvent(playerId, 0L, CacheCallTypeEnum.NORMAL_CHAT, "s3", 0, "search", "search", "词", true));
        listener.onLlmCallComplete(new LlmCallEvent(playerId, 0L, CacheCallTypeEnum.NORMAL_CHAT, false, false, "ok", null, 0));

        ArgumentCaptor<java.util.List<com.google.gson.JsonObject>> captor = ArgumentCaptor.forClass(java.util.List.class);
        verify(handler, times(2)).sendStagePush(eq(player), eq(0L), captor.capture());
        assertEquals("FAILURE", captor.getValue().get(0).get("status").getAsString());
        verify(handler, never()).sendReasoningEnd(any(), anyLong(), anyString());
    }
}
