package com.zm.kilacraftAI.llm;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 从流式响应的 server_tool_event 解析工具活动。
 *
 * @author Zm_Mmm
 * @since 2026-12-16
 */
class ToolActivityTest {

    private static final String START = """
            {"type":"call_started","step":0,"call":{"index":0,"id":"srvtoolu_s_00_x","type":"deepseek_web_search","kind":"search",
             "action":{"type":"search","queries":["Minecraft 26.4","更新内容"]}}}
            """;
    /**
     * 实测的结束事件：只有调用身份与状态，不带种类与动作
     */
    private static final String COMPLETED = """
            {"type":"call_completed","step":0,"call":{"index":0,"id":"srvtoolu_s_00_x","status":"completed",
             "sources":[{"type":"url","url":"https://a.example","title":"A"}]}}
            """;

    @Test
    @DisplayName("call_started 解析出调用标识、种类、动作与搜索词")
    void callStartedIsParsed() {
        ToolActivity activity = ToolActivity.fromEvent(JsonParser.parseString(START).getAsJsonObject());
        assertNotNull(activity);
        assertEquals("srvtoolu_s_00_x", activity.callId());
        assertEquals(0, activity.step());
        assertTrue(activity.started());
        assertEquals("search", activity.kind());
        assertEquals("search", activity.action());
        assertEquals("Minecraft 26.4 · 更新内容", activity.detail());
        assertTrue(activity.isSearch());
    }

    @Test
    @DisplayName("call_completed 与对应的 call_started 带同一个调用标识，种类与动作为空")
    void callCompletedCarriesTheSameCallId() {
        ToolActivity completed = ToolActivity.fromEvent(JsonParser.parseString(COMPLETED).getAsJsonObject());
        assertNotNull(completed);
        assertFalse(completed.started());
        assertEquals("srvtoolu_s_00_x", completed.callId());
        assertEquals("", completed.kind());
        assertEquals("", completed.action());
        assertFalse(completed.isSearch());
    }

    @Test
    @DisplayName("深度搜索的打开网页动作同样识别")
    void deepSearchOpenPageIsParsed() {
        ToolActivity activity = ToolActivity.fromEvent(JsonParser.parseString("""
                {"type":"call_started","step":1,"call":{"index":1,"id":"srvtoolu_s_00_y","kind":"deep_search",
                 "action":{"type":"open_page","url":"https://a.example/page"}}}
                """).getAsJsonObject());
        assertNotNull(activity);
        assertEquals(1, activity.step());
        assertEquals("deep_search", activity.kind());
        assertEquals("open_page", activity.action());
        assertEquals("https://a.example/page", activity.detail());
        assertTrue(activity.isSearch());
    }

    @Test
    @DisplayName("推理结束事件与缺字段的事件不会误判为工具活动或抛异常")
    void unrelatedOrIncompleteEventsAreIgnored() {
        assertNull(ToolActivity.fromEvent(JsonParser.parseString("{\"type\":\"step_reasoning_done\",\"step\":0}").getAsJsonObject()));
        assertNull(ToolActivity.fromEvent(JsonParser.parseString("{\"type\":\"call_started\",\"step\":0}").getAsJsonObject()));

        ToolActivity bare = ToolActivity.fromEvent(JsonParser.parseString("{\"type\":\"call_started\",\"call\":{\"index\":3}}").getAsJsonObject());
        assertNotNull(bare);
        assertEquals("0:3", bare.callId());
        assertEquals("", bare.kind());
        assertEquals("", bare.detail());
        assertFalse(bare.isSearch());
    }
}
