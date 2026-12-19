package com.zm.kilacraftAI.handler;

import com.zm.kilacraftAI.llm.CitationProcessor;
import com.zm.kilacraftAI.llm.ToolActivity;

import java.util.List;
import java.util.UUID;

/**
 * AI 响应处理器接口
 * <p>用于统一处理 AI 的响应结果。
 *
 * @author Zm_Mmm
 * @since 2026-03-25
 */
public interface AIResponseHandler {

    /**
     * 获取玩家 UUID（如果适用）
     *
     * @return 玩家 UUID，非玩家场景返回 null
     */
    UUID getPlayerId();

    /**
     * 本次调用归属的会话 ID（LLM 层 inFlight 键控 / 事件 / trace / token 统计的消费入口）。
     * default 0 = 无会话上下文（旁路调用）。
     */
    default long getSessionId() {
        return 0;
    }

    /**
     * 获取玩家名称
     *
     * @return 玩家名称或标识符
     */
    String getPlayerName();

    /**
     * 显示 AI 响应（普通模式）
     *
     * @param response 完整的 AI 响应
     */
    void showResponse(String response);

    /**
     * 显示流式响应的文本片段
     *
     * @param chunk          文本片段
     * @param currentMessage 当前累积的完整消息
     */
    void showStreamChunk(String chunk, String currentMessage);

    /**
     * 显示思考内容增量（深度思考模型的 reasoning_content 流式片段）。
     * default 空实现——只有需要转发给 Mod 的 handler 才 override。
     *
     * @param delta            思考内容增量
     * @param currentReasoning 当前累积的完整思考内容
     */
    default void showReasoningChunk(String delta, String currentReasoning) {
    }

    /**
     * 思考内容结束（正文即将开始输出）。
     * default 空实现——handler 可据此触发 UI 折叠等行为。
     */
    default void showReasoningEnd() {
    }

    /**
     * 处理错误
     *
     * @param errorMessage 错误信息
     */
    void handleError(String errorMessage);

    /**
     * 是否启用流式输出
     *
     * @return true 启用流式输出
     */
    boolean isStreamOutputEnabled();

    /**
     * 是否计入玩家 LLM 预算。
     *
     * <p>与 {@link #getPlayerId()} 解耦：返回真实 playerId 的调用会被注册进 inFlightCalls
     * （可被取消），但只有此方法返回 true 才计入预算。意图识别等物理隔离内部步骤
     * 返回 false（可取消但不消耗玩家预算）。default true 保持现有实现语义不变。</p>
     */
    default boolean countsToBudget() {
        return true;
    }

    /**
     * 模型在服务端执行了一次工具活动（如联网搜索的开始与结束）
     *
     * @param activity 工具活动
     */
    default void showToolActivity(ToolActivity activity) {
    }

    /**
     * 本次回复引用的来源（已清理、去重），在 {@link #showResponse(String)} 之前调用
     *
     * @param sources 来源列表，没有引用时为空
     */
    default void showSources(List<CitationProcessor.Source> sources) {
    }

    /**
     * 是否允许请求携带服务端工具（如原生联网搜索）。
     *
     * <p>只有面向玩家的普通对话允许：返回文本由调用方自己展示的接口，不该悄悄多出搜索与来源块。</p>
     *
     * @return true 允许
     */
    default boolean allowsServerTools() {
        return false;
    }
}
