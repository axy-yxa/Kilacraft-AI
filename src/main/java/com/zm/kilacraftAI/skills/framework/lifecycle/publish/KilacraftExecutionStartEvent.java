package com.zm.kilacraftAI.skills.framework.lifecycle.publish;

import org.bukkit.event.HandlerList;

import java.util.UUID;

/**
 * 技能执行开始事件——任务执行（PAE 开环或 ReAct 闭环首轮）发起前发布。
 * <p>事件不可变、仅供观察；String 字段为内部枚举 name() 的扁平化值。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-16
 */
public final class KilacraftExecutionStartEvent extends KilacraftLifecycleEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final String goal;
    private final int stepCount;
    private final int maxRounds;

    public KilacraftExecutionStartEvent(UUID playerId, long sessionId, String goal, int stepCount, int maxRounds) {
        super(playerId, sessionId);
        this.goal = goal;
        this.stepCount = stepCount;
        this.maxRounds = maxRounds;
    }

    /**
     * 任务总体目标。
     */
    public String getGoal() {
        return goal;
    }

    /**
     * 编排步骤数。
     */
    public int getStepCount() {
        return stepCount;
    }

    /**
     * ReAct-Batch 最大轮次（1 = PAE 开环，裁决跳过）。
     */
    public int getMaxRounds() {
        return maxRounds;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
