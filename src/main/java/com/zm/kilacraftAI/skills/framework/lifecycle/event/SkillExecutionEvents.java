package com.zm.kilacraftAI.skills.framework.lifecycle.event;

import com.zm.kilacraftAI.skills.framework.SkillResult;
import com.zm.kilacraftAI.skills.framework.SkillStatus;

import java.util.UUID;

/**
 * 技能执行级生命周期事件 record 集合（第三层钩子 {@code SkillExecutionHook} 的事件数据）。
 *
 * <p>字段语义：StepEvent 为单步执行标识与结果（状态/消息/轮次/耗时），SkillLogEvent 为 skill_log 审计同源数据。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-11
 */
public final class SkillExecutionEvents {

    private SkillExecutionEvents() {
    }

    /**
     * 步骤开始 / 完成事件。
     * status / message / evidence / elapsedMs 在 start 时为 null / null / null / 0。
     * evidence 为 {@code SkillResult.evidence} 的原始摘录（构造点已按单步封顶截断），
     * 供 trace / Mod 段推送 / 公开事件消费。
     */
    public record StepEvent(UUID playerId, long sessionId, String stepId, String skillName, String action,
                            SkillStatus status, String message, String evidence, int round, long elapsedMs) {
    }

    /**
     * skill_log 审计写入事件（与持久化的 skill_log 同源数据）。
     */
    public record SkillLogEvent(UUID playerId, long sessionId, String skillName, String action, String entities,
                                SkillResult result, String source, int round) {
    }
}
