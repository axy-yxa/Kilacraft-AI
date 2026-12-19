package com.zm.kilacraftAI.service.lifecycle;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.zm.kilacraftAI.common.enums.CacheCallTypeEnum;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.i18n.I18nService;
import com.zm.kilacraftAI.service.conversation.SessionKey;
import com.zm.kilacraftAI.service.fileops.FileOpsAuditSanitizer;
import com.zm.kilacraftAI.skills.framework.lifecycle.LlmCallHook;
import com.zm.kilacraftAI.skills.framework.lifecycle.RequestLifecycleHook;
import com.zm.kilacraftAI.skills.framework.lifecycle.SkillExecutionHook;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.LlmCallEvents.LlmCallEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.LlmCallEvents.ReasoningEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.LlmCallEvents.ToolCallEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.RequestLifecycleEvents.RequestEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.RequestLifecycleEvents.VerdictEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.SkillExecutionEvents.StepEvent;
import com.zm.kilacraftAI.skills.server.FileOpsSkill;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 请求级执行轨迹收集器——把一次 AI 请求生命周期内所有阶段的产出（reasoning 思考链 +
 * 技能执行 + 裁决结论）按时间顺序累积，终态一次性序列化为 trace JSON 随对话持久化。
 *
 * <p>DB（conversation.trace）是真源，收集器是 per-request 临时累积器，终态消费后即清除。
 * onReasoningChunk 持续累积 reasoning delta——HTTP 中断导致 onLlmCallComplete 未触发时，
 * getAndSerialize 仍把残留 pendingReasoning 封段带出。</p>
 *
 * <p>线程安全：同一玩家请求串行（生命周期互斥），跨玩家 ConcurrentHashMap。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-12
 */
public final class RequestTraceCollector implements LlmCallHook, SkillExecutionHook, RequestLifecycleHook {

    private static final RequestTraceCollector INSTANCE = new RequestTraceCollector();

    private final Map<SessionKey, TraceState> states = new ConcurrentHashMap<>();
    /**
     * 当前正在进行的 reasoning（中断兜底：onLlmCallComplete 未触发时仍有累积值）
     */
    private final Map<SessionKey, PendingReasoning> pendingReasoning = new ConcurrentHashMap<>();
    /**
     * reasoning 段开始时间（首次 onReasoningChunk 记录，onLlmCallComplete/中断兜底算耗时）
     */
    private final Map<SessionKey, Long> reasoningStart = new ConcurrentHashMap<>();
    /**
     * reasoning 段的插入位置（首次 chunk 时记录的队列长度）。同一次 LLM 调用的响应回调链上，
     * showResponse（→裁决段入列）先于 fireLlmCallComplete（→思考段入列）同步执行——
     * 思考段按完成顺序追加会排到自己的产物（裁决段）之后，重开面板历史顺序错乱。
     * 按开始时捕获的位置插入即恢复时间序（调用串行，思考期间无其他段插入）。
     */
    private final Map<SessionKey, Integer> reasoningInsertIndex = new ConcurrentHashMap<>();
    /**
     * verdict 段开始时间（onVerdictStart 记录，onVerdictComplete 算耗时）
     */
    private final Map<SessionKey, Long> verdictStart = new ConcurrentHashMap<>();

    /**
     * 模型原生工具活动（联网搜索）的开始时间与明细，结束时回查
     */
    private final ToolCallStageTracker toolCalls = new ToolCallStageTracker();

    private RequestTraceCollector() {
    }

    public static RequestTraceCollector getInstance() {
        return INSTANCE;
    }

    @Override
    public void onRequestBegin(RequestEvent event) {
        // 新请求开始：清理上一请求残留（防取消路径未消费导致泄漏）
        SessionKey key = new SessionKey(event.playerId(), event.sessionId());
        states.remove(key);
        pendingReasoning.remove(key);
        reasoningStart.remove(key);
        reasoningInsertIndex.remove(key);
        verdictStart.remove(key);
    }

    @Override
    public void onReasoningChunk(ReasoningEvent event) {
        if (event.playerId() == null) return;
        // 首次 chunk 记 reasoning 段开始时间 + 队列插入位置（onLlmCallComplete 算耗时/插回时间序）
        SessionKey key = new SessionKey(event.playerId(), event.sessionId());
        reasoningStart.putIfAbsent(key, System.currentTimeMillis());
        reasoningInsertIndex.putIfAbsent(key, stateFor(key).stages.size());
        // 持续更新当前阶段的累积 reasoning（中断时 onLlmCallComplete 可能不触发，靠这里留底）
        pendingReasoning.put(key, new PendingReasoning(event.cacheCallType(), event.accumulated()));
    }

    @Override
    public void onLlmCallComplete(LlmCallEvent event) {
        if (event.playerId() == null) return;
        SessionKey key = new SessionKey(event.playerId(), event.sessionId());
        PendingReasoning pr = pendingReasoning.remove(key);
        Long start = reasoningStart.remove(key);
        Integer insertIdx = reasoningInsertIndex.remove(key);
        // 优先用 event.reasoning()（完整）；回退 pendingReasoning.accumulated（中断兜底已写入则同值）
        String reasoning = event.reasoning();
        if (reasoning == null || reasoning.isEmpty()) {
            reasoning = pr != null ? pr.accumulated() : null;
        }
        if (reasoning != null && !reasoning.isEmpty()) {
            JsonObject stage = new JsonObject();
            stage.addProperty("type", "reasoning");
            stage.addProperty("phase", phaseLabel(event.cacheCallType()));
            stage.addProperty("content", reasoning);
            if (start != null) {
                stage.addProperty("elapsedMs", System.currentTimeMillis() - start);
            }
            TraceState s = stateFor(key);
            int idx = insertIdx == null ? s.stages.size() : Math.min(insertIdx, s.stages.size());
            s.stages.add(idx, stage);
        }
        // 没等到结束事件的工具调用按失败补进轨迹：与实时推送的收尾一致
        List<JsonObject> unfinished = toolCalls.onLlmCallComplete(event.playerId(), event.sessionId());
        if (!unfinished.isEmpty()) {
            stateFor(key).stages.addAll(unfinished);
        }
    }

    /**
     * 模型的原生联网搜索：每次调用在轨迹里留一张终态卡。进行中的那张不进轨迹——
     * 轨迹是事后回看，只需要结果；开始事件先记下，结束时才有完整的耗时
     */
    @Override
    public void onToolCall(ToolCallEvent event) {
        if (event.playerId() == null) return;
        JsonObject stage = toolCalls.onToolCall(event);
        // 开始事件只用于记下这次调用（回查明细与开始时间），不进轨迹
        if (stage != null && !event.started()) {
            stateFor(new SessionKey(event.playerId(), event.sessionId())).stages.add(stage);
        }
    }

    @Override
    public void onStepComplete(StepEvent event) {
        if (event.playerId() == null || event.status() == null) return;
        JsonObject stage = new JsonObject();
        stage.addProperty("type", "skill");
        stage.addProperty("stepId", event.stepId());
        stage.addProperty("skill", event.skillName());
        stage.addProperty("action", event.action());
        stage.addProperty("status", event.status().name());
        if (event.message() != null) {
            stage.addProperty("message", FileOpsSkill.sanitizeLifecyclePayload(event.skillName(), event.message()));
        }
        if (event.evidence() != null && !event.evidence().isEmpty()) {
            stage.addProperty("evidence", FileOpsSkill.sanitizeLifecyclePayload(event.skillName(), event.evidence()));
        }
        stage.addProperty("round", event.round());
        stage.addProperty("elapsedMs", event.elapsedMs());
        stateFor(new SessionKey(event.playerId(), event.sessionId())).stages.add(stage);
    }

    @Override
    public void onVerdictStart(VerdictEvent event) {
        if (event.playerId() == null) return;
        verdictStart.put(new SessionKey(event.playerId(), event.sessionId()), System.currentTimeMillis());
    }

    @Override
    public void onVerdictComplete(VerdictEvent event) {
        if (event.playerId() == null || event.verdict() == null) return;
        Long start = verdictStart.remove(new SessionKey(event.playerId(), event.sessionId()));
        JsonObject stage = new JsonObject();
        stage.addProperty("type", "verdict");
        stage.addProperty("round", event.round());
        stage.addProperty("mode", event.verdict().mode().name());
        if (event.verdict().reasoning() != null) {
            // 裁决输入含技能实参原文，reasoning 可能复述密钥——密钥形态兜底掩码
            stage.addProperty("reasoning", FileOpsAuditSanitizer.maskSecretAssignments(event.verdict().reasoning()));
        }
        if (start != null) {
            stage.addProperty("elapsedMs", System.currentTimeMillis() - start);
        }
        stateFor(new SessionKey(event.playerId(), event.sessionId())).stages.add(stage);
    }

    /**
     * 是否有可持久化的轨迹内容（中断兜底用——无内容则不写历史，这轮丢弃）。
     */
    public boolean hasContent(UUID playerId, long sessionId) {
        if (playerId == null) return false;
        SessionKey key = new SessionKey(playerId, sessionId);
        if (pendingReasoning.containsKey(key)) return true;
        TraceState s = states.get(key);
        return s != null && !s.stages.isEmpty();
    }

    /**
     * 取出并清空该玩家的轨迹 JSON（一次性消费）。
     * 含残留 pendingReasoning 的封段（中断时思考到一半的内容）。
     * 无内容返回 null。
     */
    public String getAndSerialize(UUID playerId, long sessionId) {
        if (playerId == null) return null;
        SessionKey key = new SessionKey(playerId, sessionId);
        TraceState s = states.remove(key);
        PendingReasoning pr = pendingReasoning.remove(key);
        Long reasoningElapsedStart = reasoningStart.remove(key);
        reasoningInsertIndex.remove(key);
        verdictStart.remove(key);
        // 中断兜底：残留的 pendingReasoning 封段（onLlmCallComplete 未触发）——
        // phase 复用缓存类型标注（PendingReasoning 记录了 cacheCallType），客户端展示语义不变
        if (pr != null && pr.accumulated() != null && !pr.accumulated().isEmpty()) {
            if (s == null) s = new TraceState();
            JsonObject stage = new JsonObject();
            stage.addProperty("type", "reasoning");
            stage.addProperty("phase", phaseLabel(pr.cacheCallType()));
            stage.addProperty("content", pr.accumulated());
            if (reasoningElapsedStart != null) {
                stage.addProperty("elapsedMs", System.currentTimeMillis() - reasoningElapsedStart);
            }
            s.stages.add(stage);
        }
        if (s == null || s.stages.isEmpty()) return null;
        PluginLoggerUtil.debug("执行轨迹", "执行轨迹序列化：{} 个阶段", s.stages.size());
        JsonObject trace = new JsonObject();
        JsonArray arr = new JsonArray(s.stages.size());
        for (JsonObject stage : s.stages) arr.add(stage);
        trace.add("stages", arr);
        return trace.toString();
    }

    /**
     * 从已收集的 skill 段生成执行进度摘要文本（中断时 assistant content 用，供下次 LLM 续读）。
     * 不消费状态（getAndSerialize 会消费）。
     * 完全无内容返回 null（调用方据此跳过写入）。
     */
    public String buildInterruptSummary(UUID playerId, long sessionId) {
        if (playerId == null) return null;
        SessionKey key = new SessionKey(playerId, sessionId);
        TraceState s = states.get(key);
        boolean hasPending = pendingReasoning.get(key) != null;
        if (s == null && !hasPending) return null;

        List<JsonObject> skills = new ArrayList<>();
        if (s != null) {
            for (JsonObject stage : s.stages) {
                if ("skill".equals(stage.get("type").getAsString())) skills.add(stage);
            }
        }
        if (!skills.isEmpty()) {
            PluginLoggerUtil.debug("执行轨迹", "中断摘要生成：{} 个技能段", skills.size());
            StringBuilder sb = new StringBuilder(I18nService.tr("[任务中断，执行进度]"));
            for (JsonObject skill : skills) {
                sb.append("\n- ").append(skill.get("stepId").getAsString()).append(": [").append(skill.get("status").getAsString()).append("] ");
                if (skill.has("message")) sb.append(skill.get("message").getAsString());
            }
            return sb.toString();
        }
        // 有 reasoning 但无 skill 执行（意图识别 / 思考阶段中断）
        return I18nService.tr("[任务中断，正在思考中]");
    }

    private TraceState stateFor(SessionKey key) {
        return states.computeIfAbsent(key, k -> new TraceState());
    }

    private String phaseLabel(CacheCallTypeEnum type) {
        if (type == null) return "unknown";
        return switch (type) {
            case INTENT_PHASE1, INTENT_PHASE2 -> "intent";
            case VERDICT -> "verdict";
            case SECONDARY_ANALYSIS, NORMAL_CHAT -> "analysis";
            case PENDING_RESUME -> "pending";
            default -> type.name().toLowerCase();
        };
    }

    private static final class TraceState {
        final List<JsonObject> stages = new ArrayList<>();
    }

    private record PendingReasoning(CacheCallTypeEnum cacheCallType, String accumulated) {
    }
}
