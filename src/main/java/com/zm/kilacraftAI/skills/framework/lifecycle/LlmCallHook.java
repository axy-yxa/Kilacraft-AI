package com.zm.kilacraftAI.skills.framework.lifecycle;

import com.zm.kilacraftAI.skills.framework.lifecycle.event.LlmCallEvents.LlmCallEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.LlmCallEvents.ReasoningEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.LlmCallEvents.ToolCallEvent;

/**
 * LLM 调用级生命周期钩子（第二层）—— 每次模型调用的细粒度事件。
 *
 * <p>挂在唯一咽喉 {@code GenericLLMProvider.processRequestWithCustomSystemPrompt}，
 * 按 {@link com.zm.kilacraftAI.common.enums.CacheCallTypeEnum} 区分调用阶段。</p>
 *
 * <p><b>核心价值</b>：无论哪个阶段调 LLM，reasoning 都能经 {@link #onReasoningChunk} 被捕获。
 * 消费者按 cacheCallType 路由到不同展示区域（意图分析/参数提取/裁决/最终回复的思考折叠框），
 * 不依赖 handler 链路的逐层转发（silentHandler 不转发 reasoning，钩子绕过此限制）。</p>
 *
 * <p><b>内置消费者</b>：{@code ModLifecycleListener}（思考流与原生联网搜索的阶段卡转 Mod 协议包）、
 * {@code RequestTraceCollector}（写进执行轨迹）、{@code LifecycleEventPublisher}（转成公开 Bukkit
 * 事件，第三方的接入面；{@link #onToolCall} 不转）。钩子接口不进 SPI jar。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-11
 */
public interface LlmCallHook {

    /**
     * LLM 调用开始。
     */
    default void onLlmCallStart(LlmCallEvent event) {
    }

    /**
     * 思考过程增量（SSE delta.reasoning_content）。按 cacheCallType 区分阶段。
     */
    default void onReasoningChunk(ReasoningEvent event) {
    }

    /**
     * 模型在服务端执行了一次工具活动（原生联网搜索的开始与结束）。
     */
    default void onToolCall(ToolCallEvent event) {
    }

    /**
     * LLM 调用完成（含完整 response / reasoning / totalTokens）。
     */
    default void onLlmCallComplete(LlmCallEvent event) {
    }
}
