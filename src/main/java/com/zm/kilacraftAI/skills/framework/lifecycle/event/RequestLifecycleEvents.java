package com.zm.kilacraftAI.skills.framework.lifecycle.event;

import com.zm.kilacraftAI.common.enums.ConversationSourceEnum;
import com.zm.kilacraftAI.common.enums.OutputScenarioEnum;
import com.zm.kilacraftAI.skills.framework.lifecycle.CancelCause;
import com.zm.kilacraftAI.skills.framework.task.AnalysisSummary;
import com.zm.kilacraftAI.skills.framework.task.ExecutionVerdict;
import com.zm.kilacraftAI.skills.framework.task.TaskPlan;

import java.util.UUID;

/**
 * 请求级生命周期事件 record 集合（第一层钩子 {@code RequestLifecycleHook} 的事件数据）。
 *
 * <p>所有事件不可变、线程安全（record 天然不可变）；playerId 始终用 UUID 而非 Player 对象，
 * 消费者按需查 {@code Bukkit.getPlayer(uuid)}，避免持有可变引用。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-11
 */
public final class RequestLifecycleEvents {

    private RequestLifecycleEvents() {
    }

    /**
     * 请求开始 / 结束事件（elapsedMs 在 begin 时为 0）。
     */
    public record RequestEvent(UUID playerId, long sessionId, String message, ConversationSourceEnum source,
                               long generation, long elapsedMs) {
    }

    /**
     * 请求取消事件（横切，任意阶段均可触发）。
     */
    public record CancelEvent(UUID playerId, long sessionId, CancelCause cause, long generation) {
    }

    /**
     * 意图识别开始 / 完成事件（taskPlan / isValid 在 start 时为 null / false）。
     */
    public record RecognitionEvent(UUID playerId, long sessionId, String userInput, TaskPlan taskPlan, boolean isValid) {
    }

    /**
     * 技能执行开始事件。
     */
    public record ExecutionEvent(UUID playerId, long sessionId, TaskPlan plan, int maxRounds) {
    }

    /**
     * 裁决开始 / 完成事件（verdict 在 start 时为 null）。
     */
    public record VerdictEvent(UUID playerId, long sessionId, int round, int maxRounds,
                               AnalysisSummary summary, ExecutionVerdict verdict) {
    }

    /**
     * REPLAN 重规划事件。
     * newPlan 在触发时为 null（重规划尚未发生——新 plan 由随后的意图识别生成）。
     */
    public record ReplanEvent(UUID playerId, long sessionId, String attemptRecord, TaskPlan newPlan, int round) {
    }

    /**
     * 最终回复生成开始 / 完成事件（response / reasoning 在 start 时为 null）。
     */
    public record ResponseEvent(UUID playerId, long sessionId, OutputScenarioEnum scenario,
                                String response, String reasoning) {
    }
}
