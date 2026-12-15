package com.zm.kilacraftAI.skills.framework.task;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link AnalysisSummary} 单元测试：重点覆盖 NEED_INFO 统计单列（"需确认"）行为。
 */
class AnalysisSummaryTest {

    @Test
    @DisplayName("statistics needInfo=0：统计行含 成功/失败/跳过，无 需确认（普通场景零变化）")
    void zeroNeedConfirm_noNeedConfirmLabel() {
        String p = new AnalysisSummary().userMessage("hi")
                .addResult("SUCCESS", "ok")
                .statistics(1, 0, 0, 0)
                .buildPrompt();
        assertTrue(p.contains("成功"), "应含成功标签");
        assertTrue(p.contains("失败"));
        assertTrue(p.contains("跳过"));
        assertFalse(p.contains("需确认"), "无 NEED_INFO 时不应出现需确认");
    }

    @Test
    @DisplayName("statistics needInfo>0：统计行追加 需确认，且逐条标记仍正确")
    void fourArgStats_needConfirmShown() {
        String p = new AnalysisSummary().userMessage("转一半")
                .addResult("step_1", "SUCCESS", "余额: 1000")
                .addResult("step_2", "NEED_INFO", "确认转账?")
                .statistics(1, 0, 0, 1)
                .buildPrompt();
        assertTrue(p.contains("需确认"), "needInfo>0 时应显示需确认");
        assertTrue(p.contains("[NEED_INFO]"), "逐条 NEED_INFO 标记应呈现");
        assertTrue(p.contains("[SUCCESS]"));
        assertTrue(p.contains("step_1") && p.contains("step_2"));
    }

    @Test
    @DisplayName("statistics needInfo>0 但其它为 0：仍追加 需确认")
    void onlyNeedConfirm() {
        String p = new AnalysisSummary()
                .addResult("s1", "NEED_INFO", "确认?")
                .statistics(0, 0, 0, 1)
                .buildPrompt();
        assertTrue(p.contains("需确认"));
    }

    @Test
    @DisplayName("statistics 各计数正确（含失败、跳过、需确认共存）")
    void mixedCounts() {
        String p = new AnalysisSummary()
                .addResult("s1", "SUCCESS", "a")
                .addResult("s2", "FAILURE", "b")
                .addResult("s3", "NEED_INFO", "c")
                .addResult("s4", "SKIPPED", "d")
                .statistics(1, 1, 1, 1)
                .buildPrompt();
        assertTrue(p.contains("需确认"));
        assertTrue(p.contains("[FAILURE]"));
        assertTrue(p.contains("[SKIPPED]"));
    }

    @Test
    @DisplayName("statistics 链式返回 this")
    void statistics_returnsSelf() {
        AnalysisSummary s = new AnalysisSummary();
        assertSame(s, s.statistics(1, 0, 0, 0));
        assertSame(s, s.statistics(1, 0, 0, 1));
    }

    @Test
    @DisplayName("addResult（单/多步骤）：stepId 与消息进入 [执行结果]")
    void addResult_rendered() {
        String p = new AnalysisSummary()
                .addResult("step_1", "SUCCESS", "完成")
                .addResult("msg-only", "FAILURE", "出错")
                .buildPrompt();
        assertTrue(p.contains("step_1"));
        assertTrue(p.contains("完成"));
        assertTrue(p.contains("出错"));
    }

    @Test
    @DisplayName("userMessage / taskGoal 均呈现")
    void userInputAndGoalRendered() {
        String p = new AnalysisSummary().userMessage("玩家的话").taskGoal("任务目标").buildPrompt();
        assertTrue(p.contains("玩家的话"));
        assertTrue(p.contains("任务目标"));
    }

    @Test
    @DisplayName("injectEventTrigger：事件描述作为结果呈现")
    void injectEventTrigger_rendered() {
        String p = new AnalysisSummary().userMessage("desc")
                .injectEventTrigger("事件触发：玩家上线")
                .buildPrompt();
        assertTrue(p.contains("事件触发：玩家上线"));
    }

    @Test
    @DisplayName("reasoning 为空：buildPrompt 不含 [识别说明] 区域（普通场景零漂移）")
    void noReasoning_noRecognitionNotes() {
        String p = new AnalysisSummary().userMessage("hi")
                .addResult("SUCCESS", "ok")
                .statistics(1, 0, 0, 0)
                .buildPrompt();
        assertFalse(p.contains("[识别说明]"), "未注入 reasoning 时不应输出 [识别说明] 区域");
        assertFalse(p.contains("无法执行"));
    }

    @Test
    @DisplayName("reasoning 注入：buildPrompt 在 [用户输入] 之后输出 [识别说明] 区域（含能力缺口说明）")
    void withReasoning_rendered() {
        String p = new AnalysisSummary().userMessage("hi")
                .reasoning("用户请求传送到上次死亡位置，但可用技能中没有直接传送动作，无法执行传送")
                .addResult("SUCCESS", "ok")
                .statistics(1, 0, 0, 0)
                .buildPrompt();
        assertTrue(p.contains("[识别说明]"), "注入 reasoning 后应输出 [识别说明] 区域");
        assertTrue(p.contains("无法执行"), "能力缺口说明应原样呈现");
        int userIdx = p.indexOf("[用户输入]");
        int recIdx = p.indexOf("[识别说明]");
        assertTrue(userIdx >= 0 && recIdx > userIdx, "[识别说明] 应位于 [用户输入] 之后");
    }

    @Test
    @DisplayName("evidence 注入：[执行结果] 步骤行后以 └ 缩进行追加，且位于 [统计] 之前")
    void evidenceAppendedInResultsRegion() {
        String p = new AnalysisSummary().userMessage("查日志")
                .addResult("step_0", "log_analyze", "search", null, 1, "SUCCESS", "命中 47 处",
                        "[logs/latest.log:2] [ERROR] HikariPool timeout")
                .statistics(1, 0, 0, 0)
                .buildPrompt();
        int evidenceIdx = p.indexOf("  └ 证据: [logs/latest.log:2]");
        int stepIdx = p.indexOf("[SUCCESS] 命中 47 处");
        int resultsIdx = p.indexOf("[执行结果]");
        int statsIdx = p.indexOf("[统计]");
        assertTrue(evidenceIdx > stepIdx && stepIdx > resultsIdx, "证据行应跟在步骤行之后、位于 [执行结果] 区域内");
        assertTrue(statsIdx > evidenceIdx, "证据不越过 [统计] 边界（检索词提取边界契约）");
    }

    @Test
    @DisplayName("evidence 单步封顶：超长证据在 addResult 时截断到 PER_STEP_CAP")
    void evidenceCappedAtAddResult() {
        String huge = "z".repeat(com.zm.kilacraftAI.skills.framework.EvidenceBudget.PER_STEP_CAP + 100);
        AnalysisSummary s = new AnalysisSummary().userMessage("q")
                .addResult("step_0", "SUCCESS", "摘要", huge);
        String stored = s.getResults().get(0).evidence();
        assertTrue(stored.endsWith("[证据已截断]"));
        assertEquals(com.zm.kilacraftAI.skills.framework.EvidenceBudget.PER_STEP_CAP, stored.length());
    }
}
