package com.zm.kilacraftAI.skills.webfetch;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 从 url 参数里拆地址：分隔符的取舍与上限。
 *
 * <p>模型填进来的可能是多个地址，也可能夹着句末标点；地址里的英文逗号属于查询串，不能当分隔符。</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-16
 */
class WebFetchSkillUrlSplitTest {

    @Test
    @DisplayName("单个地址原样保留")
    void singleUrl() {
        assertEquals(List.of("https://a.example/x"), WebFetchSkill.splitUrls("  https://a.example/x  "));
    }

    @Test
    @DisplayName("换行、空格、中文逗号、中文分号都能分隔多个地址")
    void multipleUrlsSeparatedByWhitespaceOrChinesePunctuation() {
        assertEquals(List.of("https://a.example/1", "https://b.example/2"), WebFetchSkill.splitUrls("https://a.example/1\nhttps://b.example/2"));
        assertEquals(List.of("https://a.example/1", "https://b.example/2"), WebFetchSkill.splitUrls("https://a.example/1 https://b.example/2"));
        assertEquals(List.of("https://a.example/1", "https://b.example/2"), WebFetchSkill.splitUrls("https://a.example/1，https://b.example/2；"));
    }

    @Test
    @DisplayName("按出现顺序去重，最多取前 3 个")
    void dedupedInOrderAndCapped() {
        String raw = "https://a.example/1 https://b.example/2 https://a.example/1 https://c.example/3 https://d.example/4 https://e.example/5";
        assertEquals(List.of("https://a.example/1", "https://b.example/2", "https://c.example/3"), WebFetchSkill.splitUrls(raw));
    }

    @Test
    @DisplayName("英文逗号不作分隔符：查询串里的逗号留在地址里，粘连的句读标点被去掉")
    void asciiCommaIsNotASeparator() {
        assertEquals(List.of("https://a.example/search?q=x,y"), WebFetchSkill.splitUrls("https://a.example/search?q=x,y"));
        assertEquals(List.of("https://a.example/x", "https://b.example/y"), WebFetchSkill.splitUrls("https://a.example/x, https://b.example/y"));
        assertEquals(List.of("https://a.example/x"), WebFetchSkill.splitUrls("https://a.example/x。"));
        assertEquals(List.of("https://a.example/x"), WebFetchSkill.splitUrls("https://a.example/x."));
    }

    @Test
    @DisplayName("协议头大小写不敏感；没有 http(s) 地址时得到空列表")
    void schemeIsCaseInsensitiveAndNonHttpIsRejected() {
        assertEquals(List.of("HTTP://a.example/x", "https://b.example/y"), WebFetchSkill.splitUrls("HTTP://a.example/x https://b.example/y"));
        assertTrue(WebFetchSkill.splitUrls("a.example").isEmpty());
        assertTrue(WebFetchSkill.splitUrls("ftp://a.example/x 例子.测试").isEmpty());
        assertTrue(WebFetchSkill.splitUrls("   ").isEmpty());
    }
}
