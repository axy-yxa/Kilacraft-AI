package com.zm.kilacraftAI.skills.framework.lifecycle.publish;

import com.zm.kilacraftAI.skills.framework.SkillStatus;
import org.bukkit.event.HandlerList;

import java.util.UUID;

/**
 * 技能步骤完成事件——单步执行结束后发布。
 * <p>事件不可变、仅供观察；String 字段为内部枚举 name() 的扁平化值。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-16
 */
public final class KilacraftStepCompleteEvent extends KilacraftLifecycleEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final String stepId;
    private final String skillName;
    private final String action;
    private final SkillStatus status;
    private final String message;
    private final String evidence;
    private final int round;
    private final long elapsedMs;

    public KilacraftStepCompleteEvent(UUID playerId, long sessionId, String stepId, String skillName, String action, SkillStatus status, String message, String evidence, int round, long elapsedMs) {
        super(playerId, sessionId);
        this.stepId = stepId;
        this.skillName = skillName;
        this.action = action;
        this.status = status;
        this.message = message;
        this.evidence = evidence;
        this.round = round;
        this.elapsedMs = elapsedMs;
    }

    /**
     * 步骤标识。
     */
    public String getStepId() {
        return stepId;
    }

    /**
     * 技能名。
     */
    public String getSkillName() {
        return skillName;
    }

    /**
     * 动作名。
     */
    public String getAction() {
        return action;
    }

    /**
     * 执行结果状态（SUCCESS / FAILURE / NEED_INFO / SKIPPED）。
     */
    public SkillStatus getStatus() {
        return status;
    }

    /**
     * 结果消息（技能返回的裸文本）。
     */
    public String getMessage() {
        return message;
    }

    /**
     * 原始证据摘录（{@code SkillResult.evidence}，已单步封顶；无证据为 null）。
     */
    public String getEvidence() {
        return evidence;
    }

    /**
     * 所属执行轮次。
     */
    public int getRound() {
        return round;
    }

    /**
     * 单步耗时（毫秒）。
     */
    public long getElapsedMs() {
        return elapsedMs;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
