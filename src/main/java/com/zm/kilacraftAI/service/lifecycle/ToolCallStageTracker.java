package com.zm.kilacraftAI.service.lifecycle;

import com.google.gson.JsonObject;
import com.zm.kilacraftAI.llm.ToolActivity;
import com.zm.kilacraftAI.service.conversation.SessionKey;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.LlmCallEvents.ToolCallEvent;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 把模型的原生工具活动（联网搜索的开始与结束）整理成阶段对象，供实时推送与执行轨迹共用。
 *
 * <p>阶段对象与技能执行段同构（{@code type=skill}）：开始时产出进行中的那张，结束时产出终态的那张，
 * 两张共用同一个 {@code stepId}，客户端按 {@code (type, stepId)} 合并。结束事件不带搜索词与网址，
 * 所以开始事件要先记下来，结束时回查。每个消费者各持一个实例，互不串扰。</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-19
 */
public final class ToolCallStageTracker {

    private static final String RUNNING = "running";
    private static final String SUCCESS = "SUCCESS";
    private static final String FAILURE = "FAILURE";

    /**
     * 一次已开始、尚未结束的调用
     */
    private record Started(String action, String detail, long startedAt) {
    }

    private final Map<SessionKey, Map<String, Started>> inProgress = new ConcurrentHashMap<>();

    /**
     * 处理一次工具活动。
     *
     * @return 开始事件返回进行中的阶段，结束事件返回成功的阶段；重复的开始、找不到对应开始的结束返回 null
     */
    public JsonObject onToolCall(ToolCallEvent event) {
        if (event.playerId() == null) {
            return null;
        }
        SessionKey key = new SessionKey(event.playerId(), event.sessionId());
        Map<String, Started> calls = inProgress.computeIfAbsent(key, k -> new ConcurrentHashMap<>());
        if (event.started()) {
            if (calls.putIfAbsent(event.callId(), new Started(event.action(), event.detail(), System.currentTimeMillis())) != null) {
                return null;
            }
            return stage(event.callId(), event.action(), event.detail(), RUNNING, 0);
        }
        Started started = calls.remove(event.callId());
        if (started == null) {
            return null;
        }
        return stage(event.callId(), started.action(), started.detail(), SUCCESS, System.currentTimeMillis() - started.startedAt());
    }

    /**
     * 模型调用结束：没等到结束事件的调用按失败收尾，避免残留到同一会话的下一次调用
     *
     * @return 需要补发的失败阶段，没有则为空
     */
    public List<JsonObject> onLlmCallComplete(UUID playerId, long sessionId) {
        Map<String, Started> calls = inProgress.remove(new SessionKey(playerId, sessionId));
        if (calls == null || calls.isEmpty()) {
            return List.of();
        }
        long now = System.currentTimeMillis();
        return calls.entrySet().stream()
                .map(entry -> stage(entry.getKey(), entry.getValue().action(), entry.getValue().detail(), FAILURE, now - entry.getValue().startedAt()))
                .toList();
    }

    private static JsonObject stage(String callId, String action, String detail, String status, long elapsedMs) {
        JsonObject stage = new JsonObject();
        stage.addProperty("type", "skill");
        stage.addProperty("stepId", "native_" + callId);
        stage.addProperty("skill", ToolActivity.STAGE_SKILL);
        stage.addProperty("action", action);
        stage.addProperty("status", status);
        if (detail != null && !detail.isEmpty()) {
            stage.addProperty("message", detail);
        }
        stage.addProperty("round", 0);
        stage.addProperty("elapsedMs", elapsedMs);
        stage.addProperty("native", true);
        return stage;
    }
}
