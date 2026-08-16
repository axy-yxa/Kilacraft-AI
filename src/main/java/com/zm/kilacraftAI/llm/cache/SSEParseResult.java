package com.zm.kilacraftAI.llm.cache;

import com.google.gson.JsonObject;
import org.jetbrains.annotations.Nullable;

/**
 * SSE 流式解析结果，包含完整响应文本、最后一个 chunk 的 usage 对象、完整思考内容。
 * <p>
 * reasoning 供生命周期钩子回传完整思考链（RequestTraceCollector 按阶段封段）。
 *
 * @author Zm_Mmm
 * @since 2026-07-30
 */
public record SSEParseResult(String content, @Nullable JsonObject usage, @Nullable String reasoning) {

}
