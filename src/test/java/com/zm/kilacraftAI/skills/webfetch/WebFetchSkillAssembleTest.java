package com.zm.kilacraftAI.skills.webfetch;

import com.zm.kilacraftAI.skills.framework.SkillResult;
import com.zm.kilacraftAI.skills.framework.SkillStatus;
import com.zm.kilacraftAI.skills.webfetch.WebFetchSkill.FetchResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 抓取结果组装成技能结果：单个地址、多个地址、部分失败、全部失败。
 *
 * @author Zm_Mmm
 * @since 2026-12-16
 */
class WebFetchSkillAssembleTest {

    @Test
    @DisplayName("单个地址成功：标题行 + 可选的问题 + 正文，data 为 url/title/content/question")
    void singleSuccess() {
        SkillResult result = WebFetchSkill.assemble(List.of("https://a.example/"),
                List.of(new FetchResult("A", "a")), "讲了什么");

        assertTrue(result.isSuccess());
        assertEquals(SkillStatus.SUCCESS, result.getStatus());
        assertEquals("已抓取网页: A\n问题: 讲了什么\n---\na", result.getMessage());
        assertEquals(Map.of("url", "https://a.example/", "title", "A", "content", "a", "question", "讲了什么"), result.getData());
    }

    @Test
    @DisplayName("单个地址失败：返回失败，原因是抓取给出的提示")
    void singleFailure() {
        SkillResult result = WebFetchSkill.assemble(List.of("https://a.example/"), List.of(new FetchResult(null, "网页抓取失败，HTTP 404")), "");

        assertFalse(result.isSuccess());
        assertEquals("网页抓取失败，HTTP 404", result.getMessage());
    }

    @Test
    @DisplayName("多个地址部分失败：正文按序编号，失败地址列在末尾，整体仍算成功")
    void multipleWithPartialFailure() {
        SkillResult result = WebFetchSkill.assemble(
                List.of("https://a.example/", "https://b.example/", "https://c.example/"),
                List.of(new FetchResult("A", "a"), new FetchResult("", "b"), new FetchResult(null, "网页抓取失败，HTTP 404")), "");

        assertTrue(result.isSuccess());
        assertEquals(String.join("\n",
                "已抓取 2 个网页：",
                "[1] A",
                "---",
                "a",
                "",
                "[2] https://b.example/",
                "---",
                "b",
                "",
                "以下地址抓取失败：",
                "- https://c.example/：网页抓取失败，HTTP 404"), result.getMessage());

        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) result.getData();
        assertEquals("https://a.example/", data.get("url"));
        assertEquals("A", data.get("title"));
        assertEquals("a", data.get("content"));
        assertNull(data.get("question"));
        assertEquals(List.of(
                Map.of("url", "https://a.example/", "title", "A", "content", "a"),
                Map.of("url", "https://b.example/", "title", "", "content", "b")), data.get("results"));
        assertEquals(List.of(Map.of("url", "https://c.example/", "reason", "网页抓取失败，HTTP 404")), data.get("failed"));
    }

    @Test
    @DisplayName("多个地址全部失败：返回失败，各地址的原因逐行列出")
    void multipleAllFailed() {
        SkillResult result = WebFetchSkill.assemble(List.of("https://a.example/", "https://b.example/"),
                List.of(new FetchResult(null, "HTTP 404"), new FetchResult(null, "HTTP 503")), "");

        assertFalse(result.isSuccess());
        assertEquals("https://a.example/：HTTP 404\nhttps://b.example/：HTTP 503", result.getMessage());
        assertNull(result.getData());
    }

    @Test
    @DisplayName("多个地址带问题：问题紧跟在首行之后")
    void multipleWithQuestion() {
        SkillResult result = WebFetchSkill.assemble(List.of("https://a.example/", "https://b.example/"),
                List.of(new FetchResult("A", "a"), new FetchResult("B", "b")), "区别是什么");

        assertTrue(result.getMessage().startsWith("已抓取 2 个网页：\n问题: 区别是什么\n[1] A\n---\na"));
        assertFalse(result.getMessage().contains("抓取失败"));
    }
}
