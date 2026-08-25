package com.zm.kilacraftAI.skills.framework.lifecycle.event;

import com.zm.kilacraftAI.common.enums.CacheCallTypeEnum;

import java.util.UUID;

/**
 * LLM 调用级生命周期事件 record 集合（第二层钩子 {@code LlmCallHook} 的事件数据）。
 *
 * <p>此层钩子挂在唯一咽喉 {@code GenericLLMProvider.processRequestWithCustomSystemPrompt}，
 * 按 {@link CacheCallTypeEnum} 区分调用阶段，消费者可据此路由 reasoning 到不同展示区域。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-11
 */
public final class LlmCallEvents {

    private LlmCallEvents() {
    }

    /**
     * LLM 调用开始 / 完成事件。
     * response / reasoning / totalTokens 在 start 时为 null / 0。
     */
    public record LlmCallEvent(UUID playerId, long sessionId, CacheCallTypeEnum cacheCallType, boolean enableJson,
                               boolean enableReasoning, String response, String reasoning, int totalTokens) {
    }

    /**
     * 思考过程增量事件（SSE delta.reasoning_content）。
     * delta 为本次增量，accumulated 为当前阶段累计全文。
     */
    public record ReasoningEvent(UUID playerId, long sessionId, CacheCallTypeEnum cacheCallType, String delta, String accumulated) {
    }
}
