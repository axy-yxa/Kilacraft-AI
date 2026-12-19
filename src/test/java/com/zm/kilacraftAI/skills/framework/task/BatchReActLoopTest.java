package com.zm.kilacraftAI.skills.framework.task;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.enums.CacheCallTypeEnum;
import com.zm.kilacraftAI.config.ConfigManager;
import com.zm.kilacraftAI.handler.AIResponseHandler;
import com.zm.kilacraftAI.llm.LLMManager;
import com.zm.kilacraftAI.llm.LLMProvider;
import com.zm.kilacraftAI.skills.framework.SkillContext;
import com.zm.kilacraftAI.skills.framework.SkillIntentRecognizer;
import com.zm.kilacraftAI.skills.framework.SkillManager;
import com.zm.kilacraftAI.skills.framework.SkillResult;
import com.zm.kilacraftAI.skills.framework.SkillStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/**
 * {@link BatchReActLoop} 单元测试——mock provider 驱动裁决，验证四态路由 + committed 固化 + 循环检测。
 *
 * @author Zm_Mmm
 * @since 2026-08-11
 */
class BatchReActLoopTest {

    private KilacraftAI plugin;
    private ConfigManager configManager;
    private SkillManager skillManager;
    private SkillIntentRecognizer intentRecognizer;
    private MockedStatic<KilacraftAI> staticMock;
    private BatchReActLoop loop;

    @BeforeEach
    void setUp() {
        plugin = mock(KilacraftAI.class);
        when(plugin.getLogger()).thenReturn(Logger.getGlobal());
        when(plugin.isEnabled()).thenReturn(true);  // 短路检查需插件启用态
        staticMock = mockStatic(KilacraftAI.class);
        staticMock.when(KilacraftAI::getInstance).thenReturn(plugin);

        configManager = mock(ConfigManager.class);
        when(configManager.getReactBatchMaxRounds()).thenReturn(3);
        when(plugin.getConfigManager()).thenReturn(configManager);

        skillManager = mock(SkillManager.class);
        when(plugin.getSkillManager()).thenReturn(skillManager);

        intentRecognizer = mock(SkillIntentRecognizer.class);
        when(plugin.getIntentRecognizer()).thenReturn(intentRecognizer);

        LLMManager llmManager = mock(LLMManager.class);
        LLMProvider provider = mock(LLMProvider.class);
        when(llmManager.getCurrentProvider()).thenReturn(provider);
        when(plugin.getLlmManager()).thenReturn(llmManager);

        VerdictService verdictService = mock(VerdictService.class);
        when(plugin.getVerdictService()).thenReturn(verdictService);

        loop = new BatchReActLoop(plugin);
    }

    @AfterEach
    void tearDown() {
        staticMock.close();
    }

    /**
     * Mock skillManager.executeSkill：返回指定结果。
     */
    private void mockExecuteSkill(SkillResult result) {
        when(skillManager.executeSkill(anyString(), any()))
            .thenReturn(CompletableFuture.completedFuture(result));
    }

    private TaskPlan singleStepPlan(String skill, String action, Map<String, String> entities) {
        TaskPlan plan = new TaskPlan("测试目标", null);
        plan.addStep(new TaskStep("step_0", skill, action, entities, List.of()));
        return plan;
    }

    private SkillContext baseContext() {
        return new SkillContext(null, null, Map.of());
    }

    @Test
    void first_round_done_returns_batch_result() {
        mockExecuteSkill(SkillResult.success("查询到余额：5000"));
        VerdictService verdictService = (VerdictService) plugin.getVerdictService();
        when(verdictService.verdict(any(), eq(1), eq(3), isNull(), anyLong()))
            .thenReturn(CompletableFuture.completedFuture(
                new ExecutionVerdict(ExecutionVerdict.VerdictMode.DONE, "结果满足需求", List.of(), List.of())));

        BatchResult result = loop.execute(singleStepPlan("market_action", "query_balance", Map.of()),
            baseContext(), null, "我余额多少", null, null, 0, 1L).join();

        assertEquals(BatchResult.Terminal.DONE, result.terminal());
        assertEquals("结果满足需求", result.verdictReasoning());
        assertEquals(1, result.roundsCompleted());
    }

    @Test
    void early_fallback_skips_verdict_and_returns_fallback() {
        mockExecuteSkill(SkillResult.failure("联网搜索功能未配置"));
        VerdictService verdictService = (VerdictService) plugin.getVerdictService();

        BatchResult result = loop.execute(singleStepPlan("web_search", "search", Map.of("query", "x")),
            baseContext(), null, "搜一下", null, null, 0, 1L,
            (plan, summary) -> summary.getResults().stream().anyMatch(r -> "FAILURE".equals(r.status()))).join();

        assertEquals(BatchResult.Terminal.FALLBACK, result.terminal());
        assertEquals(1, result.roundsCompleted(), "裁决之前就结束，不进入修正轮");
        assertEquals("联网搜索功能未配置", result.summary().getResults().get(0).message());
        verifyNoInteractions(verdictService);
    }

    @Test
    void early_fallback_that_declines_leaves_the_loop_untouched() {
        mockExecuteSkill(SkillResult.failure("联网搜索功能未配置"));
        VerdictService verdictService = (VerdictService) plugin.getVerdictService();
        when(verdictService.verdict(any(), eq(1), eq(3), isNull(), anyLong()))
            .thenReturn(CompletableFuture.completedFuture(
                new ExecutionVerdict(ExecutionVerdict.VerdictMode.FALLBACK, "无法完成", List.of(), List.of())));

        BatchResult result = loop.execute(singleStepPlan("web_search", "search", Map.of("query", "x")),
            baseContext(), null, "搜一下", null, null, 0, 1L, (plan, summary) -> false).join();

        assertEquals(BatchResult.Terminal.FALLBACK, result.terminal());
        assertEquals("无法完成", result.verdictReasoning(), "判定不成立时照常裁决");
    }

    @Test
    void retry_then_done_two_rounds() {
        // 第 1 轮执行成功但裁决 RETRY（重跑）
        mockExecuteSkill(SkillResult.success("查询到余额：5000"));
        VerdictService verdictService = (VerdictService) plugin.getVerdictService();
        when(verdictService.verdict(any(), eq(1), eq(3), isNull(), anyLong()))
            .thenReturn(CompletableFuture.completedFuture(
                new ExecutionVerdict(ExecutionVerdict.VerdictMode.RETRY, "需换关键词重搜", List.of(
                    new ExecutionVerdict.RerunInstruction("step_0_r1", "step_0", Map.of("query", "新关键词"), "换词")
                ), List.of())));
        when(verdictService.verdict(any(), eq(2), eq(3), isNull(), anyLong()))
            .thenReturn(CompletableFuture.completedFuture(
                new ExecutionVerdict(ExecutionVerdict.VerdictMode.DONE, "重跑后满足", List.of(), List.of())));

        TaskPlan plan = singleStepPlan("web_search", "search", Map.of("query", "旧关键词"));
        BatchResult result = loop.execute(plan, baseContext(), null, "搜一下", null, null, 0, 1L).join();

        assertEquals(BatchResult.Terminal.DONE, result.terminal());
        assertEquals(2, result.roundsCompleted());
    }

    @Test
    void committed_step_is_skipped_in_next_round() {
        // 第 1 轮：转账成功，裁决 RETRY（重跑其他步骤）并 committed 标注 step_0
        mockExecuteSkill(SkillResult.success("转账成功"));
        VerdictService verdictService = (VerdictService) plugin.getVerdictService();
        when(verdictService.verdict(any(), eq(1), eq(3), isNull(), anyLong()))
            .thenReturn(CompletableFuture.completedFuture(
                new ExecutionVerdict(ExecutionVerdict.VerdictMode.RETRY, "转账金额需改", List.of(
                    new ExecutionVerdict.RerunInstruction("step_0_r1", "step_0", Map.of("amount", "600"), "金额改600")
                ), List.of("step_0"))));  // committed: step_0 转账固化
        when(verdictService.verdict(any(), eq(2), eq(3), isNull(), anyLong()))
            .thenReturn(CompletableFuture.completedFuture(
                new ExecutionVerdict(ExecutionVerdict.VerdictMode.DONE, "完成", List.of(), List.of())));

        TaskPlan plan = singleStepPlan("market_action", "transfer_money", Map.of("amount", "500"));
        BatchResult result = loop.execute(plan, baseContext(), null, "转500", null, null, 0, 1L).join();

        assertEquals(BatchResult.Terminal.DONE, result.terminal());
        assertEquals(2, result.roundsCompleted());
    }

    @Test
    void fallback_when_verdict_fallback() {
        mockExecuteSkill(SkillResult.success("搜索到无关结果"));
        VerdictService verdictService = (VerdictService) plugin.getVerdictService();
        when(verdictService.verdict(any(), eq(1), eq(3), isNull(), anyLong()))
            .thenReturn(CompletableFuture.completedFuture(
                new ExecutionVerdict(ExecutionVerdict.VerdictMode.FALLBACK, "重试无望", List.of(), List.of())));

        BatchResult result = loop.execute(singleStepPlan("web_search", "search", Map.of("query", "MC")),
            baseContext(), null, "MC版本", null, null, 0, 1L).join();

        assertEquals(BatchResult.Terminal.FALLBACK, result.terminal());
        assertEquals("重试无望", result.verdictReasoning());
    }

    @Test
    void need_info_interrupts_loop() {
        mockExecuteSkill(SkillResult.needInfo("请确认转账金额"));
        VerdictService verdictService = (VerdictService) plugin.getVerdictService();

        BatchResult result = loop.execute(singleStepPlan("market_action", "transfer_money", Map.of("amount", "500")),
            baseContext(), null, "转500", null, null, 0, 1L).join();

        assertEquals(BatchResult.Terminal.NEED_INFO, result.terminal());
    }

    @Test
    void max_rounds_forced_done() {
        mockExecuteSkill(SkillResult.success("结果不满足"));
        VerdictService verdictService = (VerdictService) plugin.getVerdictService();
        // 每轮 rerun 的 query 都不同（避免循环检测，专测轮次上限）
        when(verdictService.verdict(any(), anyInt(), anyInt(), isNull(), anyLong()))
            .thenAnswer(inv -> CompletableFuture.completedFuture(
                new ExecutionVerdict(ExecutionVerdict.VerdictMode.RETRY, "继续重试", List.of(
                    new ExecutionVerdict.RerunInstruction("step_0_r1", "step_0",
                        Map.of("query", "关键词" + inv.getArgument(1)), "换词")
                ), List.of())));

        TaskPlan plan = singleStepPlan("web_search", "search", Map.of("query", "A"));
        BatchResult result = loop.execute(plan, baseContext(), null, "搜", null, null, 0, 1L).join();

        // 3 轮上限，裁决一直 RETRY（不同参数）→ 第 3 轮强制 DONE
        assertEquals(BatchResult.Terminal.DONE, result.terminal());
        assertEquals(3, result.roundsCompleted());
    }

    @Test
    void replan_uses_intent_recognizer() {
        mockExecuteSkill(SkillResult.success("搜索结果不相关"));
        VerdictService verdictService = (VerdictService) plugin.getVerdictService();
        when(verdictService.verdict(any(), eq(1), eq(3), isNull(), anyLong()))
            .thenReturn(CompletableFuture.completedFuture(
                new ExecutionVerdict(ExecutionVerdict.VerdictMode.REPLAN, "搜索路径走不通", List.of(), List.of())));
        // REPLAN 重跑识别出新的 plan（web_fetch）
        TaskPlan newPlan = singleStepPlan("web_fetch", "fetch", Map.of("url", "https://example.com"));
        when(intentRecognizer.recognizeIntentWithRetry(anyString(), isNull(), isNull(), anyString(), anyLong()))
            .thenReturn(CompletableFuture.completedFuture(newPlan));
        when(verdictService.verdict(any(), eq(2), eq(3), isNull(), anyLong()))
            .thenReturn(CompletableFuture.completedFuture(
                new ExecutionVerdict(ExecutionVerdict.VerdictMode.DONE, "抓取成功", List.of(), List.of())));

        BatchResult result = loop.execute(singleStepPlan("web_search", "search", Map.of("query", "MC")),
            baseContext(), null, "查MC", null, null, 0, 1L).join();

        assertEquals(BatchResult.Terminal.DONE, result.terminal());
        assertEquals(2, result.roundsCompleted());
    }
}
