package com.zm.kilacraftAI.skills.framework.lifecycle.publish;

import org.bukkit.event.HandlerList;

import java.util.UUID;

/**
 * 思考内容增量事件——SSE 流解析到 reasoning_content 增量时发布。
 * <p>事件不可变、仅供观察；String 字段为内部枚举 name() 的扁平化值。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-16
 */
public final class KilacraftReasoningChunkEvent extends KilacraftLifecycleEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final String cacheCallType;
    private final String delta;
    private final String accumulated;

    public KilacraftReasoningChunkEvent(UUID playerId, long sessionId, String cacheCallType, String delta, String accumulated) {
        super(playerId, sessionId);
        this.cacheCallType = cacheCallType;
        this.delta = delta;
        this.accumulated = accumulated;
    }

    /**
     * 调用类型（CacheCallTypeEnum 枚举名，区分思考所属阶段）。
     */
    public String getCacheCallType() {
        return cacheCallType;
    }

    /**
     * 本次思考增量。
     */
    public String getDelta() {
        return delta;
    }

    /**
     * 当前阶段累计思考全文。
     */
    public String getAccumulated() {
        return accumulated;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
