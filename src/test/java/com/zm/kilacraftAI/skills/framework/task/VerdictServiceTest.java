package com.zm.kilacraftAI.skills.framework.task;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.enums.CacheCallTypeEnum;
import com.zm.kilacraftAI.config.ConfigManager;
import com.zm.kilacraftAI.handler.AIResponseHandler;
import com.zm.kilacraftAI.llm.LLMManager;
import com.zm.kilacraftAI.llm.LLMProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link VerdictService} 单元测试——验证 JSON 解析、降级机制、user 内容组装格式。
 *
 * @author Zm_Mmm
 * @since 2026-08-11
 */
class VerdictServiceTest {

    private static final String SYSTEM_PROMPT = "你是质检员";
    private static final int ROUND = 1;
    private static final int MAX_ROUNDS = 3;

    private KilacraftAI plugin;
    private ConfigManager configManager;
    private LLMManager llmManager;
    private LLMProvider provider;
    private MockedStatic<KilacraftAI> staticMock;
    private VerdictService verdictService;

    @BeforeEach
    void setUp() {
        plugin = mock(KilacraftAI.class);
        when(plugin.getLogger()).thenReturn(Logger.getGlobal());
        staticMock = mockStatic(KilacraftAI.class);
        staticMock.when(KilacraftAI::getInstance).thenReturn(plugin);

        configManager = mock(ConfigManager.class);
        when(configManager.getVerdictPrompt()).thenReturn(SYSTEM_PROMPT);
        when(plugin.getConfigManager()).thenReturn(configManager);

        llmManager = mock(LLMManager.class);
        provider = mock(LLMProvider.class);
        when(llmManager.getCurrentProvider()).thenReturn(provider);
        when(plugin.getLlmManager()).thenReturn(llmManager);

        verdictService = new VerdictService(plugin);
    }

    @AfterEach
    void tearDown() {
        staticMock.close();
    }

    /**
     * Mock provider 在被调用时通过 handler.showResponse 回调驱动 responseFuture（与生产同构）。
     */
    private void mockProviderResponse(String response) {
        when(provider.processRequestWithCustomSystemPrompt(
            any(), any(), any(), any(), any(), anyBoolean(), anyBoolean(), anyBoolean(), any()))
            .thenAnswer(inv -> {
                AIResponseHandler handler = inv.getArgument(3);
                handler.showResponse(response);
                return new CompletableFuture<>();
            });
    }

    private AnalysisSummary buildSummary(String userMessage, String status, String message) {
        return new AnalysisSummary()
            .userMessage(userMessage)
            .addResult("step_0", status, message);
    }

    @Test
    void done_response_parsed() {
        mockProviderResponse("{\"mode\":\"DONE\",\"reasoning\":\"结果已回答问题\",\"reruns\":[]}");

        ExecutionVerdict verdict = verdictService.verdict(
            buildSummary("我余额多少", "SUCCESS", "余额: 5000"), ROUND, MAX_ROUNDS, null, 0).join();

        assertEquals(ExecutionVerdict.VerdictMode.DONE, verdict.mode());
        assertEquals("结果已回答问题", verdict.reasoning());
        assertTrue(verdict.reruns().isEmpty());
    }

    @Test
    void retry_response_parsed_with_reruns() {
        String json = "{\"mode\":\"RETRY\",\"reasoning\":\"结果与问题无关\","
            + "\"reruns\":[{\"newStepId\":\"step_0_r1\",\"originStepId\":\"step_0\","
            + "\"entityOverrides\":{\"query\":\"新关键词\"},\"reason\":\"改用全称\"}]}";
        mockProviderResponse(json);

        ExecutionVerdict verdict = verdictService.verdict(
            buildSummary("MC版本", "SUCCESS", "搜索到无关结果"), ROUND, MAX_ROUNDS, null, 0).join();

        assertEquals(ExecutionVerdict.VerdictMode.RETRY, verdict.mode());
        assertEquals(1, verdict.reruns().size());
        assertEquals("step_0_r1", verdict.reruns().get(0).newStepId());
        assertEquals("新关键词", verdict.reruns().get(0).entityOverrides().get("query"));
    }

    @Test
    void empty_response_downgrades_to_done() {
        mockProviderResponse("");

        ExecutionVerdict verdict = verdictService.verdict(
            buildSummary("问题", "SUCCESS", "结果"), ROUND, MAX_ROUNDS, null, 0).join();

        assertEquals(ExecutionVerdict.VerdictMode.DONE, verdict.mode());
    }

    @Test
    void error_response_downgrades_to_done() {
        mockProviderResponse("§c请求超时");

        ExecutionVerdict verdict = verdictService.verdict(
            buildSummary("问题", "SUCCESS", "结果"), ROUND, MAX_ROUNDS, null, 0).join();

        assertEquals(ExecutionVerdict.VerdictMode.DONE, verdict.mode());
    }

    @Test
    void malformed_json_downgrades_to_done() {
        mockProviderResponse("这不是JSON");

        ExecutionVerdict verdict = verdictService.verdict(
            buildSummary("问题", "SUCCESS", "结果"), ROUND, MAX_ROUNDS, null, 0).join();

        assertEquals(ExecutionVerdict.VerdictMode.DONE, verdict.mode());
    }

    @Test
    void markdown_fence_stripped_before_parse() {
        mockProviderResponse("```json\n{\"mode\":\"DONE\",\"reasoning\":\"ok\"}\n```");

        ExecutionVerdict verdict = verdictService.verdict(
            buildSummary("问题", "SUCCESS", "结果"), ROUND, MAX_ROUNDS, null, 0).join();

        assertEquals(ExecutionVerdict.VerdictMode.DONE, verdict.mode());
        assertEquals("ok", verdict.reasoning());
    }

    @Test
    void null_provider_downgrades_to_done() {
        when(llmManager.getCurrentProvider()).thenReturn(null);

        ExecutionVerdict verdict = verdictService.verdict(
            buildSummary("问题", "SUCCESS", "结果"), ROUND, MAX_ROUNDS, null, 0).join();

        assertEquals(ExecutionVerdict.VerdictMode.DONE, verdict.mode());
    }

    @Test
    void empty_prompt_downgrades_to_done() {
        when(configManager.getVerdictPrompt()).thenReturn("");

        ExecutionVerdict verdict = verdictService.verdict(
            buildSummary("问题", "SUCCESS", "结果"), ROUND, MAX_ROUNDS, null, 0).join();

        assertEquals(ExecutionVerdict.VerdictMode.DONE, verdict.mode());
    }

    @Test
    void user_content_contains_three_markers_and_data() {
        mockProviderResponse("{\"mode\":\"DONE\",\"reasoning\":\"ok\"}");
        verdictService.verdict(
            buildSummary("玩家问题", "SUCCESS", "执行结果"), ROUND, MAX_ROUNDS, null, 0).join();

        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(provider).processRequestWithCustomSystemPrompt(
            captor.capture(), any(), any(), any(), any(),
            anyBoolean(), anyBoolean(), anyBoolean(), any());

        String userContent = captor.getValue();
        assertTrue(userContent.contains("[玩家原始问题]"), userContent);
        assertTrue(userContent.contains("[本轮结果]"), userContent);
        assertTrue(userContent.contains("[当前轮次]"), userContent);
        assertTrue(userContent.contains("玩家问题"), userContent);
        assertTrue(userContent.contains("执行结果"), userContent);
        assertTrue(userContent.contains("第 1 / 3 轮"), userContent);
    }

    @Test
    void user_content_contains_step_meta_round_and_time() {
        mockProviderResponse("{\"mode\":\"DONE\",\"reasoning\":\"ok\"}");
        AnalysisSummary summary = new AnalysisSummary()
            .userMessage("昨天的微博热搜")
            .addResult("step_0", "web_search", "search", java.util.Map.of("query", "微博热搜"), 1, "SUCCESS", "5条结果");
        verdictService.verdict(summary, ROUND, MAX_ROUNDS, null, 0).join();

        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(provider).processRequestWithCustomSystemPrompt(
            captor.capture(), any(), any(), any(), any(),
            anyBoolean(), anyBoolean(), anyBoolean(), any());

        String userContent = captor.getValue();
        // 时间行：时间敏感结果的语义判定锚点
        assertTrue(userContent.contains("【当前时间（系统自动注入）】"), userContent);
        // 步骤行：stepId + skill.action(实参) + 轮次——裁决构造 entityOverrides 的参数名来源
        assertTrue(userContent.contains("step_0 web_search.search(query=微博热搜) [第 1 轮]: [SUCCESS] 5条结果"), userContent);
    }

    @Test
    void user_content_appends_evidence_under_budget() {
        mockProviderResponse("{\"mode\":\"DONE\",\"reasoning\":\"ok\"}");
        String evidence = "[logs/latest.log:2] [ERROR] HikariPool-1 - Timeout waiting for connection";
        AnalysisSummary summary = new AnalysisSummary()
            .userMessage("服务器为什么卡")
            .addResult("step_0", "log_analyze", "search", java.util.Map.of("pattern", "ERROR"), 1, "SUCCESS", "命中 47 处", evidence);
        verdictService.verdict(summary, ROUND, MAX_ROUNDS, null, 0).join();

        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(provider).processRequestWithCustomSystemPrompt(
            captor.capture(), any(), any(), any(), any(),
            anyBoolean(), anyBoolean(), anyBoolean(), any());

        String userContent = captor.getValue();
        // 证据以缩进 └ 行跟进步骤行之后（预算内原样）
        assertTrue(userContent.contains("  └ 证据: " + evidence), userContent);
        int stepLine = userContent.indexOf("[SUCCESS] 命中 47 处");
        int evidenceLine = userContent.indexOf("└ 证据: ");
        assertTrue(stepLine >= 0 && evidenceLine > stepLine, "证据行应位于步骤行之后");
    }

    @Test
    void user_content_evidence_over_budget_truncated_with_marker() {
        mockProviderResponse("{\"mode\":\"DONE\",\"reasoning\":\"ok\"}");
        // 三步各 1500（合计 4500 超全局预算 4000）：水位分摊 fair=1333，全部截断并标注
        String big1 = "A".repeat(1500);
        String big2 = "B".repeat(1500);
        String big3 = "C".repeat(1500);
        AnalysisSummary summary = new AnalysisSummary()
            .userMessage("问题")
            .addResult("step_0", "log_analyze", "search", null, 1, "SUCCESS", "摘要1", big1)
            .addResult("step_1", "log_analyze", "search", null, 1, "SUCCESS", "摘要2", big2)
            .addResult("step_2", "log_analyze", "search", null, 1, "SUCCESS", "摘要3", big3);
        verdictService.verdict(summary, ROUND, MAX_ROUNDS, null, 0).join();

        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(provider).processRequestWithCustomSystemPrompt(
            captor.capture(), any(), any(), any(), any(),
            anyBoolean(), anyBoolean(), anyBoolean(), any());

        String userContent = captor.getValue();
        assertTrue(userContent.contains("[证据已截断]"), userContent);
        // 每段证据截到公平份额（1333 减标注占用），不出现完整 1500 连续段
        assertFalse(userContent.contains(big1), "超份额的证据不应全量出现");
        long aRun = userContent.chars().filter(c -> c == 'A').count();
        assertTrue(aRun <= 1333, "A 段长度应受公平份额约束，实际 " + aRun);
    }

    @Test
    void user_content_legacy_line_without_meta_keeps_old_format() {
        mockProviderResponse("{\"mode\":\"DONE\",\"reasoning\":\"ok\"}");
        verdictService.verdict(
            buildSummary("玩家问题", "SUCCESS", "执行结果"), ROUND, MAX_ROUNDS, null, 0).join();

        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(provider).processRequestWithCustomSystemPrompt(
            captor.capture(), any(), any(), any(), any(),
            anyBoolean(), anyBoolean(), anyBoolean(), any());

        String userContent = captor.getValue();
        assertTrue(userContent.contains("- step_0: [SUCCESS] 执行结果"), userContent);
    }

    @Test
    void verdict_cache_call_type_passed_to_provider() {
        mockProviderResponse("{\"mode\":\"DONE\",\"reasoning\":\"ok\"}");
        verdictService.verdict(
            buildSummary("问题", "SUCCESS", "结果"), ROUND, MAX_ROUNDS, null, 0).join();

        verify(provider).processRequestWithCustomSystemPrompt(
            any(), any(), any(), any(), any(),
            anyBoolean(), anyBoolean(), anyBoolean(), eq(CacheCallTypeEnum.VERDICT));
    }
}
