package com.zm.kilacraftAI.service.knowledge;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * KnowledgeRetriever 单元测试（流程驱动 F5：分块算法 + 余弦相似度）。
 *
 * <p>Tier 1，零 Mock。反射调用 private 方法。</p>
 *
 * @author Zm_Mmm
 * @since 2026-06-16
 */
class KnowledgeRetrieverTest {

    private final KnowledgeRetriever retriever = new KnowledgeRetriever(
        null, 5, 500, 50, 50, 5, 1.2, 0.75);

    private List<String> splitByMarkdownHeaders(String content) throws Exception {
        Method m = KnowledgeRetriever.class.getDeclaredMethod("splitByMarkdownHeaders", String.class);
        m.setAccessible(true);
        @SuppressWarnings("unchecked")
        List<String> r = (List<String>) m.invoke(retriever, content);
        return r;
    }

    private List<String> splitByParagraphs(String content) throws Exception {
        Method m = KnowledgeRetriever.class.getDeclaredMethod("splitByParagraphs", String.class);
        m.setAccessible(true);
        @SuppressWarnings("unchecked")
        List<String> r = (List<String>) m.invoke(retriever, content);
        return r;
    }

    private List<String> splitByFixedSize(String content) throws Exception {
        Method m = KnowledgeRetriever.class.getDeclaredMethod("splitByFixedSize", String.class);
        m.setAccessible(true);
        @SuppressWarnings("unchecked")
        List<String> r = (List<String>) m.invoke(retriever, content);
        return r;
    }

    private double cosineSimilarity(float[] a, float[] b, double normA, double normB) throws Exception {
        Method m = KnowledgeRetriever.class.getDeclaredMethod("cosineSimilarity", float[].class, float[].class, double.class, double.class);
        m.setAccessible(true);
        return (double) m.invoke(retriever, a, b, normA, normB);
    }

    // ========== splitByMarkdownHeaders ==========

    @Test @DisplayName("单级标题：按 # 分割") void singleHeader() throws Exception {
        List<String> r = splitByMarkdownHeaders("# Title\nContent here\nMore text");
        assertEquals(1, r.size());
        assertTrue(r.get(0).contains("Title"));
        assertTrue(r.get(0).contains("Content"));
    }

    @Test @DisplayName("多级标题：## 和 ###") void multiLevelHeaders() throws Exception {
        List<String> r = splitByMarkdownHeaders("# H1\nintro\n## H2\ndetail\n### H3\nmore");
        assertTrue(r.size() >= 3, "应有至少 3 个分段");
    }

    @Test @DisplayName("无标题内容 → 空列表（交给策略 2）") void noHeaders() throws Exception {
        List<String> r = splitByMarkdownHeaders("plain text\nno headers");
        assertTrue(r.isEmpty());
    }

    @Test @DisplayName("空内容") void emptyContent() throws Exception {
        assertTrue(splitByMarkdownHeaders("").isEmpty());
    }

    // ========== splitByParagraphs ==========

    private String pad(String s) { return s + " - extra padding to reach min chunk size fifty characters total"; }

    @Test @DisplayName("按双换行分割") void byParagraphs() throws Exception {
        List<String> r = splitByParagraphs(pad("P1") + "\n\n" + pad("P2") + "\n\n" + pad("P3"));
        assertEquals(3, r.size());
    }

    @Test @DisplayName("短段落（< MIN_CHUNK_SIZE=50）被丢弃") void shortParagraphDropped() throws Exception {
        List<String> r = splitByParagraphs("Short\n\n" + pad("Kept"));
        assertEquals(1, r.size(), "短段落应被丢弃");
    }

    @Test @DisplayName("单段落（无空行）") void singleParagraph() throws Exception {
        List<String> r = splitByParagraphs(pad("One paragraph"));
        assertEquals(1, r.size());
    }

    // ========== splitByFixedSize ==========

    @Test @DisplayName("不超过 MAX_CHUNK_SIZE(=500) 不分段") void withinLimit() throws Exception {
        String shortText = "short text";
        List<String> r = splitByFixedSize(shortText);
        assertEquals(1, r.size());
    }

    @Test @DisplayName("超出 500 字符时在句子边界切割") void oversizedCut() throws Exception {
        StringBuilder sb = new StringBuilder();
        sb.append("A".repeat(700));
        sb.insert(550, ". ");
        List<String> r = splitByFixedSize(sb.toString());
        assertTrue(r.size() >= 2, "超出限制应分段");
    }

    @Test @DisplayName("空内容") void fixedSizeEmpty() throws Exception {
        assertTrue(splitByFixedSize("").isEmpty());
    }

    @Test @DisplayName("exactly MAX_CHUNK_SIZE 不分段") void exactlyMaxSize() throws Exception {
        assertEquals(1, splitByFixedSize("A".repeat(500)).size());
    }

    @Test @DisplayName("内容长度 < CHUNK_OVERLAP 不分段也不死循环") void shorterThanOverlap() throws Exception {
        // 内容比 CHUNK_OVERLAP(50) 短时，nextStart=end 跳出循环
        assertEquals(1, splitByFixedSize("short").size());
    }

    // ========== cosineSimilarity ==========

    @Test @DisplayName("完全相同向量 → 1.0") void sameVector() throws Exception {
        float[] v = {1, 2, 3};
        double norm = Math.sqrt(1 + 4 + 9);
        assertEquals(1.0, cosineSimilarity(v, v, norm, norm), 0.0001);
    }

    @Test @DisplayName("正交向量 → 0.0") void orthogonal() throws Exception {
        assertEquals(0.0, cosineSimilarity(new float[]{1, 0}, new float[]{0, 1}, 1.0, 1.0), 0.0001);
    }

    @Test @DisplayName("反向向量 → -1.0") void opposite() throws Exception {
        float[] a = {1, 1};
        float[] b = {-1, -1};
        double norm = Math.sqrt(2);
        assertEquals(-1.0, cosineSimilarity(a, b, norm, norm), 0.0001);
    }

    @Test @DisplayName("零向量分母 → 0.0") void zeroDenominator() throws Exception {
        assertEquals(0.0, cosineSimilarity(new float[]{1, 1}, new float[]{0, 0}, Math.sqrt(2), 0.0), 0.0001);
    }

    @Test @DisplayName("长度不匹配 → 0.0") void lengthMismatch() throws Exception {
        assertEquals(0.0, cosineSimilarity(new float[]{1, 2}, new float[]{1, 2, 3}, 5.0, 5.0), 0.0001);
    }

    // ========== calculateRelevance ==========

    private double calculateRelevance(String question, String content, List<String> keywords) throws Exception {
        Method m = KnowledgeRetriever.class.getDeclaredMethod("calculateRelevance", String.class, String.class, List.class, Map.class, int.class);
        m.setAccessible(true);
        return (double) m.invoke(retriever, question, content, keywords, null, 0);
    }

    @Test @DisplayName("null question → 0.0") void nullQuestion() throws Exception {
        assertEquals(0.0, calculateRelevance(null, "content", List.of("key")), 0.001);
    }

    @Test @DisplayName("空 question → 0.0") void emptyQuestion() throws Exception {
        assertEquals(0.0, calculateRelevance("  ", "content", List.of("key")), 0.001);
    }

    @Test @DisplayName("null content → 0.0") void nullContent() throws Exception {
        assertEquals(0.0, calculateRelevance("question", null, List.of("key")), 0.001);
    }

    @Test @DisplayName("完整问题匹配 → 50+") void fullMatch() throws Exception {
        double score = calculateRelevance("diamond sword", "This is a diamond sword item.", List.of("diamond", "sword"));
        assertTrue(score >= 50.0, "完全匹配应至少获得 50 分: " + score);
    }

    @Test @DisplayName("关键词匹配 → 分数 > 0") void keywordMatch() throws Exception {
        double score = calculateRelevance("How to use commands?", "Use /help to see all available commands.", List.of("command"));
        assertTrue(score > 0.0, "关键词匹配应得分 > 0: " + score);
    }

    @Test @DisplayName("标题关键词 → 额外加权") void titleKeywordBonus() throws Exception {
        double score = calculateRelevance("command list", "# Commands Reference\nAll commands listed here.", List.of("commands"));
        assertTrue(score > 0.0, "标题匹配应有额外加权");
    }

    @Test @DisplayName("精确匹配 → 额外 +10") void exactMatchBonus() throws Exception {
        double withExact = calculateRelevance("diamond", "Diamond is a rare ore.", List.of("diamond"));
        double withoutExact = calculateRelevance("diamond", "Nothing relevant here.", List.of("diamond"));
        assertTrue(withExact > withoutExact, "精确匹配应额外加分");
    }

    @Test @DisplayName("完全不相关 → 低分") void irrelevant() throws Exception {
        double score = calculateRelevance("diamond", "The weather today is sunny.", List.of("diamond"));
        assertTrue(score < 40.0, "不相关内容应得低分: " + score);
    }
}
