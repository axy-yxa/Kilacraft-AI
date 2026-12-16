package com.zm.kilacraftAI.skills.webfetch;

import okhttp3.MediaType;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * WebFetchSkill 响应体读取的硬上限。
 *
 * <p>上限是“最多读多少”，不是“必须读到多少”：响应体不足上限时要完整返回，超过时截断到上限字节数。</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-16
 */
class WebFetchSkillBodyLimitTest {

    private static Response responseOf(String text) {
        Request request = new Request.Builder().url("https://example.com/page").build();
        return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(ResponseBody.create(text, MediaType.parse("text/html; charset=utf-8"))).build();
    }

    @Test
    @DisplayName("响应体远小于上限时完整返回")
    void smallBodyIsReturnedIntact() throws Exception {
        String html = "<html><body>你好，世界</body></html>";
        assertEquals(html, WebFetchSkill.readBodyWithLimit(responseOf(html), 2L * 1024 * 1024));
    }

    @Test
    @DisplayName("响应体恰好等于上限时完整返回")
    void bodyAtLimitIsReturnedIntact() throws Exception {
        String text = "a".repeat(1024);
        assertEquals(text, WebFetchSkill.readBodyWithLimit(responseOf(text), 1024L));
    }

    @Test
    @DisplayName("响应体超过上限时截断到上限字节数")
    void oversizedBodyIsTruncatedToLimit() throws Exception {
        String out = WebFetchSkill.readBodyWithLimit(responseOf("a".repeat(5000)), 1024L);
        assertEquals(1024, out.length());
        assertEquals("a".repeat(1024), out);
    }
}
