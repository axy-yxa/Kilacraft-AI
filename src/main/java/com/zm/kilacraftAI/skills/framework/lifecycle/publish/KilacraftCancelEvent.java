package com.zm.kilacraftAI.skills.framework.lifecycle.publish;

import com.zm.kilacraftAI.skills.framework.lifecycle.CancelCause;
import org.bukkit.event.HandlerList;

import java.util.UUID;

/**
 * 请求取消事件——请求被取消（STOP / 下线 / 关服）时发布。
 * <p>事件不可变、仅供观察；String 字段为内部枚举 name() 的扁平化值。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-16
 */
public final class KilacraftCancelEvent extends KilacraftLifecycleEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final CancelCause cause;
    private final long generation;

    public KilacraftCancelEvent(UUID playerId, long sessionId, CancelCause cause, long generation) {
        super(playerId, sessionId);
        this.cause = cause;
        this.generation = generation;
    }

    /**
     * 取消原因（STOP / QUIT / PLUGIN_DISABLE）。
     */
    public CancelCause getCause() {
        return cause;
    }

    /**
     * 被取消请求的世代号。
     */
    public long getGeneration() {
        return generation;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
