package com.zm.kilacraftAI.skills.framework.lifecycle.publish;

import org.bukkit.event.HandlerList;

import java.util.UUID;

/**
 * 重规划事件——ReAct 闭环 REPLAN 分支、重新走两阶段识别前发布。
 * <p>事件不可变、仅供观察；String 字段为内部枚举 name() 的扁平化值。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-16
 */
public final class KilacraftReplanEvent extends KilacraftLifecycleEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final int round;
    private final String attemptRecord;

    public KilacraftReplanEvent(UUID playerId, long sessionId, int round, String attemptRecord) {
        super(playerId, sessionId);
        this.round = round;
        this.attemptRecord = attemptRecord;
    }

    /**
     * 触发重规划的轮次。
     */
    public int getRound() {
        return round;
    }

    /**
     * 前轮尝试记录（已试过的技能路径与结果，供 LLM 避开）。
     */
    public String getAttemptRecord() {
        return attemptRecord;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
