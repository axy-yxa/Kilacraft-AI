package com.zm.kilacraftAI.skills.framework.lifecycle.publish;

import org.bukkit.event.HandlerList;

import java.util.UUID;

/**
 * 技能步骤开始事件——多步任务中单步执行前发布。
 * <p>事件不可变、仅供观察；String 字段为内部枚举 name() 的扁平化值。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-16
 */
public final class KilacraftStepStartEvent extends KilacraftLifecycleEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final String stepId;
    private final String skillName;
    private final String action;
    private final int round;

    public KilacraftStepStartEvent(UUID playerId, long sessionId, String stepId, String skillName, String action, int round) {
        super(playerId, sessionId);
        this.stepId = stepId;
        this.skillName = skillName;
        this.action = action;
        this.round = round;
    }

    /**
     * 步骤标识（如 step_0 / step_0_r2）。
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
     * 所属执行轮次（首轮为 0）。
     */
    public int getRound() {
        return round;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
