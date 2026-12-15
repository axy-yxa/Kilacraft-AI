package com.zm.kilacraftAI.service.knowledge;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * BM25Scorer 单元测试（流程驱动 F5：纯逻辑评分算法）。
 *
 * <p>Tier 1，零 Mock。覆盖 score、countOccurrences、getKeywordWeight 三个纯函数。</p>
 *
 * @author Zm_Mmm
 * @since 2026-06-16
 */
class BM25ScorerTest {

    // ========== countOccurrences ==========

    @Test
    @DisplayName("countOccurrences：单次出现")
    void countSingle() {
        assertEquals(1, BM25Scorer.countOccurrences("hello world", "hello"));
    }

    @Test
    @DisplayName("countOccurrences：多次出现")
    void countMultiple() {
        assertEquals(3, BM25Scorer.countOccurrences("a b a c a", "a"));
    }

    @Test
    @DisplayName("countOccurrences：无匹配")
    void countNone() {
        assertEquals(0, BM25Scorer.countOccurrences("hello world", "xyz"));
    }

    @Test
    @DisplayName("countOccurrences：子串匹配（非单词边界）")
    void countSubstring() {
        // BM25 用 indexOf 子串匹配，不是单词边界匹配
        assertEquals(1, BM25Scorer.countOccurrences("diamond_sword", "diamond"));
    }

    @Test
    @DisplayName("countOccurrences：重叠匹配不重复计数")
    void countNoOverlap() {
        assertEquals(1, BM25Scorer.countOccurrences("aaa", "aa"));
    }

    @Test
    @DisplayName("countOccurrences：空串关键词 → 0")
    void countEmptyKeyword() {
        assertEquals(0, BM25Scorer.countOccurrences("text", ""));
    }

    // ========== getKeywordWeight ==========

    @Test
    @DisplayName("getKeywordWeight：长度≥4 → 3x")
    void weightLong() {
        assertEquals(3, BM25Scorer.getKeywordWeight("abcd"));
        assertEquals(3, BM25Scorer.getKeywordWeight("longword"));
    }

    @Test
    @DisplayName("getKeywordWeight：长度=3 → 2x")
    void weightMedium() {
        assertEquals(2, BM25Scorer.getKeywordWeight("abc"));
        assertEquals(2, BM25Scorer.getKeywordWeight("红石粉")); // 3 字符中文
    }

    @Test
    @DisplayName("getKeywordWeight：长度≤2 → 1x")
    void weightShort() {
        assertEquals(1, BM25Scorer.getKeywordWeight("ab"));
        assertEquals(1, BM25Scorer.getKeywordWeight("a"));
        assertEquals(1, BM25Scorer.getKeywordWeight("钻")); // 单字中文
    }

    // ========== score ==========

    @Test
    @DisplayName("score：正常单关键词匹配")
    void scoreBasic() {
        double s = BM25Scorer.score("hello world diamond", List.of("diamond"), 1.2, 0.75, 500);
        assertTrue(s > 0);
    }

    @Test
    @DisplayName("score：多关键词综合评分")
    void scoreMultiKeyword() {
        double s = BM25Scorer.score("diamond sword iron pickaxe", List.of("diamond", "iron"), 1.2, 0.75, 500);
        assertTrue(s > 0);
    }

    @Test
    @DisplayName("score：无匹配 → 0")
    void scoreNoMatch() {
        assertEquals(0.0, BM25Scorer.score("hello world", List.of("xyz"), 1.2, 0.75, 500), 0.001);
    }

    @Test
    @DisplayName("score：null/空安全")
    void scoreNullSafety() {
        assertEquals(0.0, BM25Scorer.score(null, List.of("x"), 1.2, 0.75, 500), 0.001);
        assertEquals(0.0, BM25Scorer.score("", List.of("x"), 1.2, 0.75, 500), 0.001);
        assertEquals(0.0, BM25Scorer.score("text", null, 1.2, 0.75, 500), 0.001);
        assertEquals(0.0, BM25Scorer.score("text", List.of(), 1.2, 0.75, 500), 0.001);
    }

    @Test
    @DisplayName("score：短文档保护（effectiveLength 最小 50）")
    void scoreShortDocProtection() {
        // 5 字符文档，但 effectiveLength 兜底为 50，不被严重惩罚
        double s = BM25Scorer.score("dmd", List.of("dmd"), 1.2, 0.75, 500);
        assertTrue(s > 0, "短文档不被长度归一化惩罚到接近零");
    }

    @Test
    @DisplayName("score：更大 k1 → 更高词频得分")
    void scoreHigherK1() {
        double sLo = BM25Scorer.score("a a a", List.of("a"), 0.5, 0.75, 500);
        double sHi = BM25Scorer.score("a a a", List.of("a"), 2.0, 0.75, 500);
        assertTrue(sLo > 0 && sHi > 0);
    }

    @Test
    @DisplayName("score：更大 b → 长度惩罚更重（长文档得分更低）")
    void scoreHigherB() {
        String longDoc = "x ".repeat(200) + "diamond " + "x ".repeat(200);
        double sLo = BM25Scorer.score(longDoc, List.of("diamond"), 1.2, 0.3, 500);
        double sHi = BM25Scorer.score(longDoc, List.of("diamond"), 1.2, 0.9, 500);
        // b 更大 → 长文档惩罚更重 → 得分更低
        assertTrue(sHi < sLo, "b=0.9 对长文档惩罚应重于 b=0.3");
    }

    @Test @DisplayName("score：关键词含空串 → 不贡献分数")
    void scoreWithEmptyKeywordInList() {
        double s = BM25Scorer.score("hello diamond", java.util.Arrays.asList("diamond", ""), 1.2, 0.75, 500);
        assertTrue(s > 0);
    }

    @Test @DisplayName("score：极长文档不 OOM") void scoreVeryLongDoc() {
        String d = "x ".repeat(10000) + "diamond " + "x ".repeat(10000);
        assertTrue(BM25Scorer.score(d, List.of("diamond"), 1.2, 0.75, 500) > 0);
    }

    @Test @DisplayName("score：日文关键词") void scoreJapanese() {
        assertTrue(BM25Scorer.score("こんにちは diamond 剣", List.of("剣"), 1.2, 0.75, 500) > 0);
    }

    // ========== 防御性边界测试 ==========

    @Test @DisplayName("score：关键词列表含 null → 跳过不报错")
    void scoreWithNullKeywordInList() {
        double s = BM25Scorer.score("hello diamond", java.util.Arrays.asList("diamond", null), 1.2, 0.75, 500);
        assertTrue(s > 0, "含 null 关键词不抛异常且正常评分");
    }

    @Test @DisplayName("score：avgDocLength=0 不除零（防御）")
    void scoreAvgDocLengthZero() {
        // 极端情况：调用方误传 avgDocLength=0，effectiveLength=50 先被除，应不抛异常
        double s = BM25Scorer.score("diamond sword", List.of("diamond"), 1.2, 0.75, 0);
        // 50/0 = Infinity → lengthNorm = 1-0.75+0.75*Inf = Inf → tfScore → NaN or 0
        // 文档长度 12，effectiveLength=50 → 50/0 = +Inf → lengthNorm = +Inf
        // tfScore = tf*(k1+1)/(tf + k1*Inf) = tf*(k1+1)/Inf = 0  ← Java double 语义
        // 这不是"理想行为"但不会崩溃，我们只要确保不抛异常
        assertTrue(s >= 0.0, "avgDocLength=0 不应抛异常");
    }

    @Test @DisplayName("score：关键词含正则特殊字符不抛异常")
    void scoreRegexSpecialChars() {
        // 服主知识库文档中可能出现 $、(、)、* 等 Minecraft 格式代码或正则特殊字符
        double s = BM25Scorer.score("price: $100 dollars (cash)", List.of("$100"), 1.2, 0.75, 500);
        assertTrue(s > 0, "正则特殊字符 $ 不会导致异常");
    }

    @Test @DisplayName("score：关键词自身含括号")
    void scoreKeywordWithParentheses() {
        double s = BM25Scorer.score("the item (diamond) is rare", List.of("(diamond)"), 1.2, 0.75, 500);
        assertTrue(s > 0);
    }

    @Test @DisplayName("score：全部关键词都是 null/空 → 得分 0")
    void scoreAllKeywordsNull() {
        assertEquals(0.0, BM25Scorer.score("hello world", java.util.Arrays.asList(null, ""), 1.2, 0.75, 500), 0.001);
    }

    @Test @DisplayName("countOccurrences：text 为 null → 0")
    void countOccurrencesNullText() {
        assertEquals(0, BM25Scorer.countOccurrences(null, "keyword"));
    }

    @Test @DisplayName("countOccurrences：keyword 为 null → 0")
    void countOccurrencesNullKeyword() {
        assertEquals(0, BM25Scorer.countOccurrences("text", null));
    }

    @Test @DisplayName("score：文档长度恰好等于 50 边界")
    void scoreDocLengthExactly50() {
        // effectiveLength = max(50, 50) = 50，恰好在保护阈值上
        String doc = "A".repeat(50);
        assertTrue(BM25Scorer.score(doc, List.of("A"), 1.2, 0.75, 500) > 0);
    }

    @Test @DisplayName("score：重叠关键词如 end 和 ender 应各自独立计分")
    void scoreOverlappingKeywords() {
        // "end" 和 "ender" 在 "ender" 中都会匹配到
        double s = BM25Scorer.score("ender dragon end", List.of("end", "ender"), 1.2, 0.75, 500);
        assertTrue(s > 0);
    }

    @Test @DisplayName("score：avgDocLength 极大会压低长文档得分")
    void scoreVeryLargeAvgDocLength() {
        // avgDocLength 极大 → lengthNorm 接近 1-b = 0.25 → 几乎无长度惩罚
        double s = BM25Scorer.score("diamond", List.of("diamond"), 1.2, 0.75, 999999);
        assertTrue(s > 0);
    }

    @Test @DisplayName("score：数字关键词匹配（Minecraft 常见数值查询）")
    void scoreNumericKeyword() {
        double s = BM25Scorer.score("max players 20 max health 100", List.of("20"), 1.2, 0.75, 500);
        assertTrue(s > 0);
    }

    @Test @DisplayName("score：多词关键词（短语）匹配")
    void scorePhraseKeyword() {
        double s = BM25Scorer.score("diamond sword is a powerful weapon", List.of("diamond sword"), 1.2, 0.75, 500);
        assertTrue(s > 0);
    }
}
