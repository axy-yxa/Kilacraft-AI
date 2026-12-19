package com.zm.kilacraftAI.llm.cache;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.jetbrains.annotations.Nullable;

/**
 * SSE 流式解析结果：完整响应文本、最后一个 chunk 的 usage 对象、模型给出的引用与完整思考内容。
 * <p>
 * annotations 是流式响应末分片里的 {@code delta.annotations}，供原生联网搜索整理来源；
 * reasoning 供生命周期钩子回传完整思考链（RequestTraceCollector 按阶段封段）。
 *
 * @param content     完整响应文本
 * @param usage       最后一个 chunk 的 usage 对象（含缓存 token），没有则为 null
 * @param annotations 模型给出的引用，没有则为 null
 * @param reasoning   完整思考内容，没有则为 null
 *
 * @author Zm_Mmm
 * @since 2026-07-30
 */
public record SSEParseResult(String content, @Nullable JsonObject usage, @Nullable JsonArray annotations, @Nullable String reasoning) {

}
