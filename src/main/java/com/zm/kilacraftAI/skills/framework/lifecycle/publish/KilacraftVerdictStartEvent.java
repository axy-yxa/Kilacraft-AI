package com.zm.kilacraftAI.skills.framework.lifecycle.publish;

import org.bukkit.event.HandlerList;

import java.util.UUID;

/**
 * 裁决开始事件——VerdictService 裁决 LLM 调用前发布。
 * <p>事件不可变、仅供观察；String 字段为内部枚举 name() 的扁平化值。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-16
 */
public final class KilacraftVerdictStartEvent extends KilacraftLifecycleEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final int round;
    private final int maxRounds;

    public KilacraftVerdictStartEvent(UUID playerId, long sessionId, int round, int maxRounds) {
        super(playerId, sessionId);
        this.round = round;
        this.maxRounds = maxRounds;
    }

    /**
     * 当前裁决轮次（1 起）。
     */
    public int getRound() {
        return round;
    }

    /**
     * 最大轮次上限。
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
