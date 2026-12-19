package com.zm.kilacraftAI.llm;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.zm.kilacraftAI.common.enums.CacheCallTypeEnum;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.LlmCallEvents.ToolCallEvent;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * 模型在服务端执行的一次工具活动（联网搜索、打开网页等）
 *
 * <p>一次调用有开始与结束两条事件，靠 {@code callId} 对应：结束事件不带种类与动作，
 * 需要展示细节的消费者自己按 {@code callId} 回查开始事件。</p>
 *
 * @param callId  调用标识（事件里的 {@code call.id}，缺失时退回「步号:序号」）
 * @param step    所在的步号
 * @param kind    工具种类，如 search、deep_search；结束事件里为空
 * @param action  具体动作，如 search、open_page、find_in_page；结束事件里为空
 * @param detail  可读明细：搜索词或网址；结束事件里为空
 * @param started true 为开始，false 为结束
 *
 * @author Zm_Mmm
 * @since 2026-12-16
 */
public record ToolActivity(String callId, int step, String kind, String action, String detail, boolean started) {

    /**
     * 原生联网搜索在阶段卡与执行轨迹里使用的技能名：与内置的联网搜索技能同名，
     * 面板据此把它归进「联网搜索」分组；{@code native} 标记再把它与真正的技能执行区分开
     */
    public static final String STAGE_SKILL = "web_search";

    /**
     * 是否为搜索类活动
     */
    public boolean isSearch() {
        return "search".equals(kind) || "deep_search".equals(kind);
    }

    /**
     * 转成生命周期钩子事件
     */
    public ToolCallEvent toEvent(UUID playerId, long sessionId, @Nullable CacheCallTypeEnum cacheCallType) {
        return new ToolCallEvent(playerId, sessionId, cacheCallType, callId, step, kind, action, detail, started);
    }

    /**
     * 从流式响应里的 {@code server_tool_event} 解析；不是工具调用的开始或结束事件时返回 null
     */
    @Nullable
    public static ToolActivity fromEvent(JsonObject event) {
        String type = string(event.get("type"));
        if (!"call_started".equals(type) && !"call_completed".equals(type)) {
            return null;
        }
        JsonObject call = object(event.get("call"));
        if (call == null) {
            return null;
        }
        int step = integer(event.get("step"));
        JsonObject action = object(call.get("action"));
        return new ToolActivity(callId(call, step), step, string(call.get("kind")), action == null ? "" : string(action.get("type")),
                action == null ? "" : detail(action), "call_started".equals(type));
    }

    /**
     * 优先取网址，其次把搜索词用「 · 」连接
     */
    private static String detail(JsonObject action) {
        String url = string(action.get("url"));
        if (!url.isEmpty()) {
            return url;
        }
        JsonElement queries = action.get("queries");
        if (queries == null || !queries.isJsonArray()) {
            return "";
        }
        StringBuilder joined = new StringBuilder();
        for (JsonElement query : queries.getAsJsonArray()) {
            if (!query.isJsonPrimitive()) {
                continue;
            }
            if (!joined.isEmpty()) {
                joined.append(" · ");
            }
            joined.append(query.getAsString());
        }
        return joined.toString();
    }

    private static String callId(JsonObject call, int step) {
        String id = string(call.get("id"));
        return !id.isEmpty() ? id : step + ":" + integer(call.get("index"));
    }

    private static int integer(@Nullable JsonElement element) {
        return element != null && element.isJsonPrimitive() ? element.getAsInt() : 0;
    }

    @Nullable
    private static JsonObject object(@Nullable JsonElement element) {
        return element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
    }

    private static String string(@Nullable JsonElement element) {
        return element != null && element.isJsonPrimitive() ? element.getAsString() : "";
    }
}
