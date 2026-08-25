package com.zm.kilacraftAI.skills.framework.lifecycle.publish;

import org.bukkit.event.HandlerList;

import java.util.UUID;

/**
 * LLM 调用完成事件——单次模型调用解析完成后发布（含完整思考链与 token 数）。
 * <p>事件不可变、仅供观察；String 字段为内部枚举 name() 的扁平化值。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-16
 */
public final class KilacraftLlmCallCompleteEvent extends KilacraftLifecycleEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final String cacheCallType;
    private final boolean enableJson;
    private final boolean enableReasoning;
    private final String response;
    private final String reasoning;
    private final int totalTokens;

    public KilacraftLlmCallCompleteEvent(UUID playerId, long sessionId, String cacheCallType, boolean enableJson, boolean enableReasoning, String response, String reasoning, int totalTokens) {
        super(playerId, sessionId);
        this.cacheCallType = cacheCallType;
        this.enableJson = enableJson;
        this.enableReasoning = enableReasoning;
        this.response = response;
        this.reasoning = reasoning;
        this.totalTokens = totalTokens;
    }

    /**
     * 调用类型（CacheCallTypeEnum 枚举名）。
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

    /**
     * 最终响应内容。
     */
    public String getResponse() {
        return response;
    }

    /**
     * 完整思考链（未开启思考或调用中断时可能为 null）。
     */
    public String getReasoning() {
        return reasoning;
    }

    /**
     * 本次调用消耗的 token 总数（取不到时为 0）。
     */
    public int getTotalTokens() {
        return totalTokens;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
