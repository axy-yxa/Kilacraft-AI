package com.zm.kilacraftAI.service.lifecycle;

import com.google.gson.JsonObject;
import com.zm.kilacraftAI.common.enums.CacheCallTypeEnum;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.LlmCallEvents.ToolCallEvent;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 模型原生联网搜索的阶段对象：开始与结束的配对、终态卡回查开始明细、未结束调用的收尾。
 *
 * @author Zm_Mmm
 * @since 2026-12-19
 */
class ToolCallStageTrackerTest {

    private final UUID player = UUID.randomUUID();
    private final ToolCallStageTracker tracker = new ToolCallStageTracker();

    private ToolCallEvent start(String callId, String detail) {
        return new ToolCallEvent(player, 0L, CacheCallTypeEnum.NORMAL_CHAT, callId, 0, "search", "search", detail, true);
    }

    private ToolCallEvent end(String callId) {
        return new ToolCallEvent(player, 0L, CacheCallTypeEnum.NORMAL_CHAT, callId, 0, "", "", "", false);
    }

    @Test
    @DisplayName("开始产出进行中的卡，结束产出成功的卡：同一 stepId，明细来自开始事件")
    void startThenEndYieldsRunningThenSuccess() {
        JsonObject running = tracker.onToolCall(start("srvtoolu_1", "Minecraft 26.4 · 更新"));
        assertNotNull(running);
        assertEquals("skill", running.get("type").getAsString());
        assertEquals("native_srvtoolu_1", running.get("stepId").getAsString());
        assertEquals("web_search", running.get("skill").getAsString());
        assertEquals("search", running.get("action").getAsString());
        assertEquals("running", running.get("status").getAsString());
        assertEquals("Minecraft 26.4 · 更新", running.get("message").getAsString());
        assertEquals(0, running.get("elapsedMs").getAsLong());
        assertTrue(running.get("native").getAsBoolean());

        JsonObject done = tracker.onToolCall(end("srvtoolu_1"));
        assertNotNull(done);
        assertEquals("native_srvtoolu_1", done.get("stepId").getAsString());
        assertEquals("SUCCESS", done.get("status").getAsString());
        assertEquals("Minecraft 26.4 · 更新", done.get("message").getAsString(), "结束事件不带明细，回查开始事件");
        assertTrue(done.get("elapsedMs").getAsLong() >= 0);
    }

    @Test
    @DisplayName("playerId 为空、重复的开始、找不到开始的结束都不产出阶段")
    void invalidEventsYieldNothing() {
        ToolCallEvent first = new ToolCallEvent(player, 0L, null, "a", 0, "search", "search", "q", true);
        assertNotNull(tracker.onToolCall(first));
        assertNull(tracker.onToolCall(first), "同一个调用的开始只认一次");

        assertNull(tracker.onToolCall(new ToolCallEvent(player, 0L, null, "unknown", 0, "", "", "", false)));
        assertNull(tracker.onToolCall(new ToolCallEvent(null, 0L, CacheCallTypeEnum.NORMAL_CHAT, "no-player", 0, "search", "search", "q", true)),
                "没有玩家上下文的不追踪");
    }

    @Test
    @DisplayName("模型调用结束时，没等到结束事件的调用按失败收尾，且只收尾一次")
    void unfinishedCallsEndAsFailureOnCallComplete() {
        // 开始事件的 playerId 不能为空，这里用带玩家的事件
        assertNotNull(tracker.onToolCall(new ToolCallEvent(player, 0L, null, "b", 0, "search", "search", "词", true)));

        java.util.List<JsonObject> stages = tracker.onLlmCallComplete(player, 0L);
        assertEquals(1, stages.size());
        assertEquals("native_b", stages.get(0).get("stepId").getAsString());
        assertEquals("FAILURE", stages.get(0).get("status").getAsString());
        assertEquals("词", stages.get(0).get("message").getAsString());

        assertTrue(tracker.onLlmCallComplete(player, 0L).isEmpty());
    }
}
