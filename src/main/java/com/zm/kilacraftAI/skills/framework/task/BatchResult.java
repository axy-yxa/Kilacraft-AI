package com.zm.kilacraftAI.skills.framework.task;

/**
 * ReAct-Batch 闭环的终态结果。
 *
 * <p>terminal 标记闭环终态：DONE 转述输出、FALLBACK 回退普通 AI、NEED_INFO 中断闭环等待玩家补全。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-11
 */
public record BatchResult(Terminal terminal, AnalysisSummary summary, String verdictReasoning, int roundsCompleted) {

    /**
     * 闭环终态：DONE 转述输出；FALLBACK 回退普通 AI；NEED_INFO 中断闭环等待玩家补全。
     */
    public enum Terminal {DONE, FALLBACK, NEED_INFO}

    public static BatchResult done(AnalysisSummary summary, String verdictReasoning, int roundsCompleted) {
        return new BatchResult(Terminal.DONE, summary, verdictReasoning, roundsCompleted);
    }

    public static BatchResult fallback(AnalysisSummary summary, String verdictReasoning, int roundsCompleted) {
        return new BatchResult(Terminal.FALLBACK, summary, verdictReasoning, roundsCompleted);
    }

    public static BatchResult needInfo(AnalysisSummary summary, int roundsCompleted) {
        return new BatchResult(Terminal.NEED_INFO, summary, null, roundsCompleted);
    }
}
