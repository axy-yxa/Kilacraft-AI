package com.zm.kilacraftAI.skills.framework.lifecycle.publish;

import org.bukkit.event.HandlerList;

import java.util.UUID;

/**
 * 裁决完成事件——裁决返回 ExecutionVerdict 后发布（含超时降级）。
 * <p>事件不可变、仅供观察；String 字段为内部枚举 name() 的扁平化值。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-16
 */
public final class KilacraftVerdictCompleteEvent extends KilacraftLifecycleEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final int round;
    private final int maxRounds;
    private final String mode;
    private final String reasoning;

    public KilacraftVerdictCompleteEvent(UUID playerId, long sessionId, int round, int maxRounds, String mode, String reasoning) {
        super(playerId, sessionId);
        this.round = round;
        this.maxRounds = maxRounds;
        this.mode = mode;
        this.reasoning = reasoning;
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

    /**
     * 裁决结论（DONE / RETRY / REPLAN / FALLBACK；超时降级时为 DONE）。
     */
    public String getMode() {
        return mode;
    }

    /**
     * 裁决理由（降级或未产出时可能为 null）。
     */
    public String getReasoning() {
        return reasoning;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
