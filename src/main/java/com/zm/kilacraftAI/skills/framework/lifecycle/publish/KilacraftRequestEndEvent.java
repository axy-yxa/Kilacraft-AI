package com.zm.kilacraftAI.skills.framework.lifecycle.publish;

import org.bukkit.event.HandlerList;

import java.util.UUID;

/**
 * 请求结束事件——请求终态（endRequest 释放互斥）时发布。
 * <p>事件不可变、仅供观察；String 字段为内部枚举 name() 的扁平化值。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-16
 */
public final class KilacraftRequestEndEvent extends KilacraftLifecycleEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final String message;
    private final String source;
    private final long generation;
    private final long elapsedMs;

    public KilacraftRequestEndEvent(UUID playerId, long sessionId, String message, String source, long generation, long elapsedMs) {
        super(playerId, sessionId);
        this.message = message;
        this.source = source;
        this.generation = generation;
        this.elapsedMs = elapsedMs;
    }

    /**
     * 玩家原始消息。
     */
    public String getMessage() {
        return message;
    }

    /**
     * 对话来源（ConversationSourceEnum 枚举名）。
     */
    public String getSource() {
        return source;
    }

    /**
     * 请求世代号。
     */
    public long getGeneration() {
        return generation;
    }

    /**
     * 请求端到端耗时（毫秒）。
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
