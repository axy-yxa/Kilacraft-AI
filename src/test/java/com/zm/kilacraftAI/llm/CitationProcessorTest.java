package com.zm.kilacraftAI.llm;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import com.zm.kilacraftAI.llm.CitationProcessor.Result;
import com.zm.kilacraftAI.llm.CitationProcessor.Source;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 联网搜索回复的引用处理：内部标记的清理，以及从 annotations 整理来源。
 *
 * <p>模型写进正文的 {@code [citationurl:N]} 与返回的 sources、annotations 都对不上，只能删除；
 * 来源以 Markdown 链接的形式作为正文的一部分返回。</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-16
 */
class CitationProcessorTest {

    @Test
    @DisplayName("行内标记被删除，前后文字保留")
    void inlineMarkerIsRemoved() {
        Result result = CitationProcessor.process("根据报道[citationurl:1]，版本已发布。", null);
        assertEquals("根据报道，版本已发布。", result.text());
        assertTrue(result.sources().isEmpty());
    }

    @Test
    @DisplayName("只有「列表符 + 来源标签 + 冒号 + 标记」的行整行删除，覆盖实测到的各种写法")
    void sourceOnlyLinesAreRemoved() {
        String raw = String.join("\n",
                "第一段。",
                "",
                "**来源链接**：[citationurl:3]",
                "第二段：见[citationurl:2]。",
                "    *   **来源链接**：[citationurl:5]",
                "来源链接：[citationurl:1]",
                "*   **来源链接**：[citationurl:1]",
                "1. **参考资料**：[citationurl:2]，[citationurl:4]。",
                "- 参考：[citationurl:6]",
                "**Sources:** [citationurl:7]");
        Result result = CitationProcessor.process(raw, null);
        assertEquals("第一段。\n\n第二段：见。", result.text());
    }

    @Test
    @DisplayName("标签后面还有正文时只删标记，保留整行")
    void lineWithTextAfterMarkersIsKept() {
        Result result = CitationProcessor.process("来源：[citationurl:2] 另见官网说明", null);
        assertEquals("来源： 另见官网说明", result.text());
    }

    @Test
    @DisplayName("输出被截断、末尾只剩半个标记时，残缺的标记与它所在的来源行一并清理")
    void truncatedTrailingMarkerIsCleaned() {
        assertEquals("正文。", CitationProcessor.process("正文。\n来源链接：[citation", null).text());
        assertEquals("正文。见", CitationProcessor.process("正文。见[citationurl:1", null).text());
        assertEquals("正文。", CitationProcessor.process("正文。[CITATIONURL:", null).text());
    }

    @Test
    @DisplayName("大小写不同的标记同样被识别")
    void markerMatchingIsCaseInsensitive() {
        assertEquals("回答。", CitationProcessor.process("回答。[CitationUrl:12]", null).text());
    }

    @Test
    @DisplayName("来源按地址去重、保持顺序，标题清理方括号，缺标题时用地址")
    void sourcesAreDedupedAndTitlesCleaned() {
        JsonArray annotations = JsonParser.parseString("""
                [
                  {"type":"url_citation","url_citation":{"url":"https://a.example/x","title":"[A] 页面\\n标题","start_index":0,"end_index":5}},
                  {"type":"url_citation","url_citation":{"url":"https://b.example/y","title":"","start_index":6,"end_index":9}},
                  {"type":"url_citation","url_citation":{"url":"https://a.example/x","title":"重复","start_index":10,"end_index":12}},
                  {"type":"other","foo":1},
                  {"type":"url_citation","url_citation":{"title":"没有地址"}}
                ]
                """).getAsJsonArray();

        Result result = CitationProcessor.process("回答。", annotations);
        assertEquals(List.of(new Source("A 页面 标题", "https://a.example/x"), new Source("https://b.example/y", "https://b.example/y")),
                result.sources());
        assertEquals("回答。\n\n**来源**\n- [A 页面 标题](https://a.example/x)\n- [https://b.example/y](https://b.example/y)", result.text());
    }

    @Test
    @DisplayName("非 http(s)、含空白或右括号、无法被 URI 解析的地址被丢弃")
    void unusableUrlsAreDropped() {
        JsonArray annotations = JsonParser.parseString("""
                [
                  {"type":"url_citation","url_citation":{"url":"ftp://a.example/f","title":"ftp"}},
                  {"type":"url_citation","url_citation":{"url":"javascript:alert(1)","title":"js"}},
                  {"type":"url_citation","url_citation":{"url":"https://a.example/with space","title":"空格"}},
                  {"type":"url_citation","url_citation":{"url":"https://a.example/wiki/Foo_(film)","title":"右括号"}},
                  {"type":"url_citation","url_citation":{"url":"https://a.example/[x]","title":"方括号"}},
                  {"type":"url_citation","url_citation":{"url":"https://a.example/{bad}|^","title":"非法字符"}},
                  {"type":"url_citation","url_citation":{"url":"https://","title":"没有主机"}},
                  {"type":"url_citation","url_citation":{"url":"https://a.example/ok","title":"可用"}}
                ]
                """).getAsJsonArray();

        Result result = CitationProcessor.process("回答。", annotations);
        assertEquals(List.of(new Source("可用", "https://a.example/ok")), result.sources());
    }

    @Test
    @DisplayName("注释地址末尾的纯数字引用标记（#1）被去掉，去重按去掉后的地址算")
    void numericReferenceSuffixIsStripped() {
        JsonArray annotations = JsonParser.parseString("""
                [
                  {"type":"url_citation","url_citation":{"url":"https://www.minecraft.net/zh-hans/article/x#1","title":"A"}},
                  {"type":"url_citation","url_citation":{"url":"https://www.minecraft.net/zh-hans/article/x","title":"重复"}},
                  {"type":"url_citation","url_citation":{"url":"https://a.example/page#top","title":"保留普通锚点"}},
                  {"type":"url_citation","url_citation":{"url":"https://a.example/page#12","title":"数字锚点"}}
                ]
                """).getAsJsonArray();

        Result result = CitationProcessor.process("回答。", annotations);
        assertEquals(List.of(new Source("A", "https://www.minecraft.net/zh-hans/article/x"),
                new Source("保留普通锚点", "https://a.example/page#top"),
                new Source("数字锚点", "https://a.example/page")), result.sources());
    }

    @Test
    @DisplayName("没有 annotations 时不拼来源块，正文原样清理")
    void noAnnotationsMeansNoSourceBlock() {
        Result result = CitationProcessor.process("回答。", null);
        assertEquals("回答。", result.text());
        assertTrue(result.sources().isEmpty());
    }

    @Test
    @DisplayName("来源超过 5 条时只保留前 5 条")
    void sourcesAreCapped() {
        JsonArray annotations = new JsonArray();
        for (int i = 0; i < 8; i++) {
            annotations.add(JsonParser.parseString("{\"url_citation\":{\"url\":\"https://a.example/" + i + "\",\"title\":\"第" + i + "条\"}}"));
        }
        Result result = CitationProcessor.process("回答。", annotations);
        assertEquals(5, result.sources().size());
        assertEquals("第4条", result.sources().get(4).title());
        assertEquals(5, result.text().split("\n- ", -1).length - 1);
    }

    @Test
    @DisplayName("过长的标题按码点截断，不切开代理对")
    void longTitleIsTruncatedByCodePoints() {
        String emoji = "\uD83D\uDE00";
        JsonArray annotations = JsonParser.parseString("[{\"url_citation\":{\"url\":\"https://a.example/x\",\"title\":\"" + emoji.repeat(100) + "\"}}]")
                .getAsJsonArray();
        Source source = CitationProcessor.process("回答。", annotations).sources().get(0);
        assertEquals(80, source.title().codePointCount(0, source.title().length() - 1));
        assertEquals("…", source.title().substring(source.title().length() - 1));
    }

    @Test
    @DisplayName("forDisplay 去掉完整标记，末尾的半个标记先扣住")
    void forDisplayHoldsBackPartialMarker() {
        assertEquals("回答。", CitationProcessor.forDisplay("回答。[citationurl:3]"));
        assertEquals("回答。", CitationProcessor.forDisplay("回答。["));
        assertEquals("回答。", CitationProcessor.forDisplay("回答。[cita"));
        assertEquals("回答。", CitationProcessor.forDisplay("回答。[citationurl:"));
        assertEquals("回答。", CitationProcessor.forDisplay("回答。[citationurl:12"));
        assertEquals("回答。[普通方括号", CitationProcessor.forDisplay("回答。[普通方括号"));
        assertEquals("", CitationProcessor.forDisplay(null));
    }
}
