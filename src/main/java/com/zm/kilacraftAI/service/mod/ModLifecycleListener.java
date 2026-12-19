package com.zm.kilacraftAI.service.mod;

import com.google.gson.JsonObject;
import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.service.conversation.SessionKey;
import com.zm.kilacraftAI.service.fileops.FileOpsAuditSanitizer;
import com.zm.kilacraftAI.service.lifecycle.ToolCallStageTracker;
import com.zm.kilacraftAI.skills.framework.lifecycle.CancelCause;
import com.zm.kilacraftAI.skills.framework.lifecycle.LlmCallHook;
import com.zm.kilacraftAI.skills.framework.lifecycle.RequestLifecycleHook;
import com.zm.kilacraftAI.skills.framework.lifecycle.SkillExecutionHook;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.LlmCallEvents.LlmCallEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.LlmCallEvents.ReasoningEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.LlmCallEvents.ToolCallEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.RequestLifecycleEvents.CancelEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.RequestLifecycleEvents.RequestEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.RequestLifecycleEvents.VerdictEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.SkillExecutionEvents.StepEvent;
import com.zm.kilacraftAI.skills.server.FileOpsSkill;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Mod 协议生命周期钩子消费者——把请求生命周期事件（技能段/思考流/裁决段）
 * 统一转成 Mod 协议包，经此单一入口收敛。
 *
 * <p>实时段推送（STAGE_PUSH）与 trace 落库段（RequestTraceCollector）同源同构——
 * 实时段即 trace 段的预写，客户端「执行中」与「重开面板回看」渲染一致。</p>
 *
 * <p>线程安全：钩子在 CompletableFuture 链上触发（IO 线程），发包经 {@code ModChannelHandler.send}
 * 的 modReady 门控，{@code sendPluginMessage} 跨线程安全；各 per-session map 用 ConcurrentHashMap。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-11
 */
public class ModLifecycleListener implements RequestLifecycleHook, LlmCallHook, SkillExecutionHook {

    private final KilacraftAI plugin;

    /**
     * per-session reasoning 当前阶段（单值——SessionKey → cacheCallType.name()）。
     * 首次 chunk（put 返回 null）发 REASONING_START，onLlmCallComplete 发 REASONING_END 并清空。
     *
     * <p><b>单值依赖调用串行</b>：同请求内 LLM 调用一调用完事才下一个，onLlmCallComplete
     * 清空后下一调用首个 chunk 必然 put 返回 null。若未来同会话调用并发化，需改多值。</p>
     */
    private final Map<SessionKey, String> reasoningStage = new ConcurrentHashMap<>();

    /**
     * per-session 裁决段开始时间（onVerdictStart 记录，onVerdictComplete 算耗时）。
     */
    private final Map<SessionKey, Long> verdictStart = new ConcurrentHashMap<>();

    /**
     * 模型原生工具活动（联网搜索）的开始时间与明细，结束时回查；每张阶段卡经 pushStage 推给面板
     */
    private final ToolCallStageTracker toolCalls = new ToolCallStageTracker();

    public ModLifecycleListener(KilacraftAI plugin) {
        this.plugin = plugin;
    }

    private ModChannelHandler handler() {
        return plugin.getModChannelHandler();
    }

    private Player player(UUID uuid) {
        if (uuid == null) return null;
        return Bukkit.getPlayer(uuid);
    }

    private void pushStage(Player p, long sessionId, JsonObject stage) {
        ModChannelHandler h = handler();
        if (h != null) {
            h.sendStagePush(p, sessionId, List.of(stage));
        }
    }

    @Override
    public void onRequestBegin(RequestEvent event) {
        // 防御性清理：上一请求异常/取消可能残留 reasoningStage/verdictStart（begin/complete 配对破坏时）
        reasoningStage.remove(new SessionKey(event.playerId(), event.sessionId()));
        verdictStart.remove(new SessionKey(event.playerId(), event.sessionId()));
    }

    @Override
    public void onVerdictStart(VerdictEvent event) {
        if (event.playerId() == null) return;
        verdictStart.put(new SessionKey(event.playerId(), event.sessionId()), System.currentTimeMillis());
    }

    @Override
    public void onVerdictComplete(VerdictEvent event) {
        if (event.playerId() == null || event.verdict() == null) return;
        Player p = player(event.playerId());
        if (p == null || !p.isOnline()) return;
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
        pushStage(p, event.sessionId(), stage);
    }

    @Override
    public void onCancel(CancelEvent event) {
        // 取消时清 reasoning 状态（STOP 落在思考流式期间时，onLlmCallComplete 可能不会触发）
        reasoningStage.remove(new SessionKey(event.playerId(), event.sessionId()));
        verdictStart.remove(new SessionKey(event.playerId(), event.sessionId()));
        if (event.cause() != CancelCause.STOP) return;
        Player p = player(event.playerId());
        if (p == null || !p.isOnline()) return;
        ModChannelHandler h = handler();
        if (h != null) {
            h.sendStreamCancel(p, event.sessionId(), "stopped");
        }
    }

    @Override
    public void onReasoningChunk(ReasoningEvent event) {
        Player p = player(event.playerId());
        if (p == null || !p.isOnline()) return;
        ModChannelHandler h = handler();
        if (h == null) return;
        String stage = event.cacheCallType() != null ? event.cacheCallType().name() : null;
        // 首次 chunk（put 返回旧值 null）发 REASONING_START
        String prevStage = reasoningStage.put(new SessionKey(event.playerId(), event.sessionId()), stage);
        if (prevStage == null) {
            h.sendReasoningStart(p, event.sessionId(), stage);
        }
        h.sendReasoningChunk(p, event.sessionId(), event.delta(), stage);
    }

    @Override
    public void onLlmCallComplete(LlmCallEvent event) {
        // 有活跃 reasoning 时发 REASONING_END
        String stage = reasoningStage.remove(new SessionKey(event.playerId(), event.sessionId()));
        if (stage != null) {
            Player p = player(event.playerId());
            if (p != null && p.isOnline()) {
                ModChannelHandler h = handler();
                if (h != null) h.sendReasoningEnd(p, event.sessionId(), stage);
            }
        }
        // 模型调用已结束：没等到结束事件的工具调用按失败收尾，面板上不留「进行中」的卡。
        // 先清后判在线：玩家已下线时记录也要清掉，不残留到同一会话的下一次调用
        java.util.List<JsonObject> unfinished = toolCalls.onLlmCallComplete(event.playerId(), event.sessionId());
        if (unfinished.isEmpty()) return;
        Player p = player(event.playerId());
        if (p == null || !p.isOnline()) return;
        for (JsonObject closing : unfinished) {
            pushStage(p, event.sessionId(), closing);
        }
    }

    /**
     * 模型的原生联网搜索：开始推进行中的技能卡，结束推终态卡。以技能形态出现（skill=web_search），
     * 面板的「联网搜索」分组直接复用，客户端不需要认识新的阶段类型
     */
    @Override
    public void onToolCall(ToolCallEvent event) {
        Player p = player(event.playerId());
        if (p == null || !p.isOnline()) return;
        JsonObject stage = toolCalls.onToolCall(event);
        if (stage != null) {
            pushStage(p, event.sessionId(), stage);
        }
    }

    @Override
    public void onStepStart(StepEvent event) {
        if (event.playerId() == null) return;
        Player p = player(event.playerId());
        if (p == null || !p.isOnline()) return;
        JsonObject stage = new JsonObject();
        stage.addProperty("type", "skill");
        stage.addProperty("stepId", event.stepId());
        stage.addProperty("skill", event.skillName());
        stage.addProperty("action", event.action());
        stage.addProperty("status", "running");
        stage.addProperty("round", event.round());
        stage.addProperty("elapsedMs", 0);
        pushStage(p, event.sessionId(), stage);
    }

    @Override
    public void onStepComplete(StepEvent event) {
        if (event.playerId() == null) return;
        Player p = player(event.playerId());
        if (p == null || !p.isOnline()) return;
        JsonObject stage = new JsonObject();
        stage.addProperty("type", "skill");
        stage.addProperty("stepId", event.stepId());
        stage.addProperty("skill", event.skillName());
        stage.addProperty("action", event.action());
        stage.addProperty("status", event.status() != null ? event.status().name() : "COMPLETED");
        if (event.message() != null) {
            stage.addProperty("message", FileOpsSkill.sanitizeLifecyclePayload(event.skillName(), event.message()));
        }
        if (event.evidence() != null && !event.evidence().isEmpty()) {
            stage.addProperty("evidence", FileOpsSkill.sanitizeLifecyclePayload(event.skillName(), event.evidence()));
        }
        stage.addProperty("round", event.round());
        stage.addProperty("elapsedMs", event.elapsedMs());
        pushStage(p, event.sessionId(), stage);
    }
}
