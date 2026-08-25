package com.zm.kilacraftAI.skills.framework.lifecycle.publish;

import org.bukkit.event.HandlerList;

import java.util.UUID;

/**
 * LLM 调用开始事件——单次模型调用 HTTP 发起前发布。
 * <p>事件不可变、仅供观察；String 字段为内部枚举 name() 的扁平化值。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-16
 */
public final class KilacraftLlmCallStartEvent extends KilacraftLifecycleEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final String cacheCallType;
    private final boolean enableJson;
    private final boolean enableReasoning;

    public KilacraftLlmCallStartEvent(UUID playerId, long sessionId, String cacheCallType, boolean enableJson, boolean enableReasoning) {
        super(playerId, sessionId);
        this.cacheCallType = cacheCallType;
        this.enableJson = enableJson;
        this.enableReasoning = enableReasoning;
    }

    /**
     * 调用类型（CacheCallTypeEnum 枚举名，如 INTENT_PHASE2 / VERDICT / NORMAL_CHAT）。
     */
    public String getCacheCallType() {
        return cacheCallType;
    }

    /**
     * 是否 JSON 输出模式。
     */
    public boolean isEnableJson() {
        return enableJson;
    }

    /**
     * 是否开启思考模式。
     */
    public boolean isEnableReasoning() {
        return enableReasoning;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
