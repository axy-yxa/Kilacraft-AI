package com.zm.kilacraftAI.skills.framework;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link EvidenceBudget} 证据预算治理单测——封顶、水位分配、追加格式三分。
 *
 * @author Zm_Mmm
 * @since 2026-08-26
 */
class EvidenceBudgetTest {

    @Test
    @DisplayName("capForStep：null/短值原样返回")
    void capForStepNullAndShortPassThrough() {
        assertNull(EvidenceBudget.capForStep(null));
        assertEquals("", EvidenceBudget.capForStep(""));
        assertEquals("abc", EvidenceBudget.capForStep("abc"));
        assertEquals("x".repeat(EvidenceBudget.PER_STEP_CAP), EvidenceBudget.capForStep("x".repeat(EvidenceBudget.PER_STEP_CAP)));
    }

    @Test
    @DisplayName("capForStep：超限截断到精确封顶并带标注")
    void capForStepOverCapTruncatesWithMarker() {
        String capped = EvidenceBudget.capForStep("x".repeat(EvidenceBudget.PER_STEP_CAP + 500));
        assertEquals(EvidenceBudget.PER_STEP_CAP, capped.length(), "输出长度应精确等于封顶（标注占封顶额度）");
        assertTrue(capped.endsWith("[证据已截断]"));
        assertTrue(capped.startsWith("x".repeat(EvidenceBudget.PER_STEP_CAP - "[证据已截断]".length())));
    }

    @Test
    @DisplayName("capForStep：幂等——重复封顶不二次截断")
    void capForStepIdempotent() {
        String once = EvidenceBudget.capForStep("y".repeat(EvidenceBudget.PER_STEP_CAP * 3));
        assertEquals(once, EvidenceBudget.capForStep(once), "已封顶结果再次封顶应保持不变");
    }

    @Test
    @DisplayName("allocateShares：总量不超预算时全量放行")
    void allocateSharesUnderBudgetFullPass() {
        int[] shares = EvidenceBudget.allocateShares(Arrays.asList("aa", null, "bbbb"));
        assertArrayEquals(new int[]{2, 0, 4}, shares);
    }

    @Test
    @DisplayName("allocateShares：空列表与全 null 均为零额度")
    void allocateSharesEmptyOrNullOnly() {
        assertArrayEquals(new int[0], EvidenceBudget.allocateShares(List.of()));
        assertArrayEquals(new int[]{0, 0}, EvidenceBudget.allocateShares(Arrays.asList(null, "  ")));
    }

    @Test
    @DisplayName("allocateShares：等长超限按公平份额均分")
    void allocateSharesEqualLongSplitFairly() {
        // 3 × 1500 = 4500 > 4000 → fair = 1333，全部截到 1333
        int[] shares = EvidenceBudget.allocateShares(List.of("a".repeat(1500), "b".repeat(1500), "c".repeat(1500)));
        assertArrayEquals(new int[]{1333, 1333, 1333}, shares);
    }

    @Test
    @DisplayName("allocateShares：水位法——短证据保全，余量让给长证据")
    void allocateSharesWaterFillingSparesShort() {
        // [100, 3000, 3000]：首轮 fair=1333，100 全量放行释放额度；
        // 次轮 fair=(4000-100)/2=1950，两条长证据各得 1950
        int[] shares = EvidenceBudget.allocateShares(List.of("s".repeat(100), "l1".repeat(1500), "l2".repeat(1500)));
        assertArrayEquals(new int[]{100, 1950, 1950}, shares);
    }

    @Test
    @DisplayName("appendStepEvidence：无证据或零额度不追加")
    void appendStepEvidenceSkipsEmptyOrZero() {
        StringBuilder sb = new StringBuilder("- step_0: [SUCCESS] ok\n");
        EvidenceBudget.appendStepEvidence(sb, null, 100);
        EvidenceBudget.appendStepEvidence(sb, "  ", 100);
        EvidenceBudget.appendStepEvidence(sb, "abc", 0);
        assertEquals("- step_0: [SUCCESS] ok\n", sb.toString());
    }

    @Test
    @DisplayName("appendStepEvidence：额度内原样追加带 └ 前缀与换行")
    void appendStepEvidenceAppendsWithPrefix() {
        StringBuilder sb = new StringBuilder("- step_0: [SUCCESS] 摘要\n");
        EvidenceBudget.appendStepEvidence(sb, "[file:1] line", 100);
        assertEquals("- step_0: [SUCCESS] 摘要\n  └ 证据: [file:1] line\n", sb.toString());
    }

    @Test
    @DisplayName("appendStepEvidence：超额度截断并带标注")
    void appendStepEvidenceTruncatesWithMarker() {
        StringBuilder sb = new StringBuilder();
        EvidenceBudget.appendStepEvidence(sb, "x".repeat(100), 50);
        String out = sb.toString();
        assertTrue(out.startsWith("  └ 证据: "));
        assertTrue(out.endsWith("[证据已截断]\n"));
        assertEquals(50 + "\n".length(), out.length() - "  └ 证据: ".length(), "截断后长度应等于额度（标注占额度内空间）");
    }
}
