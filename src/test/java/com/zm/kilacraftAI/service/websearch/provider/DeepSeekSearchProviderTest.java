package com.zm.kilacraftAI.service.websearch.provider;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.config.WebConfigManager;
import com.zm.kilacraftAI.service.websearch.SearchResult;
import okhttp3.Request;
import okio.Buffer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * DeepSeekSearchProvider 单元测试——请求体的 query 长度控制与时间运算符，以及响应解析。
 *
 * <p>上游限制 query 不超过 128 个字符，且没有独立的时间范围参数：时间过滤以
 * {@code after:<日期>} 运算符拼在 query 末尾，截断时必须保住它。</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-16
 */
class DeepSeekSearchProviderTest {

    private static final int MAX_QUERY_CHARS = 128;

    private KilacraftAI plugin;
    private WebConfigManager cm;
    private DeepSeekSearchProvider provider;

    @BeforeEach
    void setUp() {
        plugin = mock(KilacraftAI.class);
        cm = mock(WebConfigManager.class);
        when(plugin.getWebConfigManager()).thenReturn(cm);
        when(cm.getDeepSeekApiKey()).thenReturn("sk-test");
        when(cm.isDeepSeekConfigured()).thenReturn(true);
        provider = new DeepSeekSearchProvider(plugin);
    }

    @Test
    @DisplayName("recency 转成 after: 运算符拼在 query 末尾")
    void recencyBecomesAfterOperator() throws IOException {
        JsonObject body = bodyOf(provider.buildRequest("DeepSeek 新版本", 5, "week"));
        assertEquals("DeepSeek 新版本 after:" + LocalDate.now().minusDays(7), body.get("query").getAsString());
    }

    @Test
    @DisplayName("搜索词超长时只截断搜索词，时间运算符完整保留")
    void truncationKeepsAfterOperator() throws IOException {
        JsonObject body = bodyOf(provider.buildRequest("词".repeat(200), 5, "month"));
        String operator = " after:" + LocalDate.now().minusDays(30);
        String query = body.get("query").getAsString();
        assertEquals(MAX_QUERY_CHARS, query.length());
        assertEquals("词".repeat(MAX_QUERY_CHARS - operator.length()) + operator, query);
    }

    @Test
    @DisplayName("没有 recency 时 query 截到上限，不带运算符")
    void truncationWithoutRecency() throws IOException {
        JsonObject body = bodyOf(provider.buildRequest("词".repeat(200), 5, null));
        assertEquals("词".repeat(MAX_QUERY_CHARS), body.get("query").getAsString());
    }

    @Test
    @DisplayName("恰好填满上限的搜索词原样保留")
    void exactFitIsUntouched() throws IOException {
        String operator = " after:" + LocalDate.now().minusDays(1);
        String words = "词".repeat(MAX_QUERY_CHARS - operator.length());
        JsonObject body = bodyOf(provider.buildRequest(words, 5, "day"));
        assertEquals(words + operator, body.get("query").getAsString());
    }

    @Test
    @DisplayName("无法识别的 recency 不追加运算符")
    void unknownRecencyAddsNoOperator() throws IOException {
        JsonObject body = bodyOf(provider.buildRequest("minecraft", 5, "hour"));
        assertEquals("minecraft", body.get("query").getAsString());
    }

    @Test
    @DisplayName("请求携带 Bearer 鉴权、条数与不取正文开关")
    void requestShape() throws IOException {
        Request request = provider.buildRequest("minecraft", 5, null);
        assertEquals("https://api.deepseek.com/v1/tools/search", request.url().toString());
        assertEquals("POST", request.method());
        assertEquals("Bearer sk-test", request.header("Authorization"));
        JsonObject body = bodyOf(request);
        assertEquals(5, body.get("count").getAsInt());
        assertFalse(body.get("need_content").getAsBoolean());
    }

    @Test
    @DisplayName("解析时优先取 summary，缺失时回退 snippet")
    void parsePrefersSummary() {
        JsonObject json = JsonParser.parseString("""
                {"results": [
                  {"title": "A", "url": "https://a.example", "summary": "长摘要", "snippet": "短摘要"},
                  {"title": "B", "url": "https://b.example", "snippet": "短摘要"}
                ]}
                """).getAsJsonObject();
        List<SearchResult> results = provider.parseResults(json, 5);
        assertEquals(2, results.size());
        assertEquals("长摘要", results.get(0).snippet());
        assertEquals("短摘要", results.get(1).snippet());
    }

    @Test
    @DisplayName("标题与链接都缺失的条目被跳过")
    void parseSkipsItemsWithoutTitleAndUrl() {
        JsonObject json = JsonParser.parseString("""
                {"results": [
                  {"title": "A", "url": "https://a.example"},
                  {"summary": "只有摘要"},
                  {"title": "B", "url": "https://b.example"}
                ]}
                """).getAsJsonObject();
        List<SearchResult> results = provider.parseResults(json, 5);
        assertEquals(List.of("A", "B"), results.stream().map(SearchResult::title).toList());
    }

    @Test
    @DisplayName("返回条数不超过 maxCount")
    void parseHonorsMaxCount() {
        JsonObject json = JsonParser.parseString("""
                {"results": [
                  {"title": "A", "url": "https://a.example"},
                  {"title": "B", "url": "https://b.example"},
                  {"title": "C", "url": "https://c.example"}
                ]}
                """).getAsJsonObject();
        List<SearchResult> results = provider.parseResults(json, 2);
        assertEquals(List.of("A", "B"), results.stream().map(SearchResult::title).toList());
    }

    @Test
    @DisplayName("响应缺少 results 时返回空列表")
    void parseEmptyResponse() {
        assertTrue(provider.parseResults(new JsonObject(), 5).isEmpty());
    }

    @Test
    @DisplayName("isConfigured 取决于 web.yml 是否配置了 DeepSeek 的 API Key")
    void configuredFollowsConfigManager() {
        assertTrue(provider.isConfigured());
        when(cm.isDeepSeekConfigured()).thenReturn(false);
        assertFalse(provider.isConfigured());
        when(plugin.getWebConfigManager()).thenReturn(null);
        assertFalse(provider.isConfigured());
    }

    private static JsonObject bodyOf(Request request) throws IOException {
        Buffer buffer = new Buffer();
        request.body().writeTo(buffer);
        return JsonParser.parseString(buffer.readUtf8()).getAsJsonObject();
    }
}
