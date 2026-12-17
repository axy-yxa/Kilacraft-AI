package com.zm.kilacraftAI.llm.cache;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.jetbrains.annotations.Nullable;

/**
 * SSE 流式解析结果：完整响应文本、最后一个 chunk 的 usage 对象，以及模型给出的引用。
 *
 * @param content     完整响应文本
 * @param usage       最后一个 chunk 的 usage 对象（含缓存 token），没有则为 null
 * @param annotations 流式响应末分片里的 {@code delta.annotations}，没有则为 null
 *
 * @author Zm_Mmm
 * @since 2026-07-30
 */
public record SSEParseResult(String content, @Nullable JsonObject usage, @Nullable JsonArray annotations) {

}
