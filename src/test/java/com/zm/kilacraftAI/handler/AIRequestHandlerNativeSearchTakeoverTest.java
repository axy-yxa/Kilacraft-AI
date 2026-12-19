package com.zm.kilacraftAI.handler;

import com.zm.kilacraftAI.llm.DeepSeekServerTools.State;
import com.zm.kilacraftAI.llm.GenericLLMProvider;
import com.zm.kilacraftAI.llm.GenericLLMProvider.NativeSearchStatus;
import com.zm.kilacraftAI.llm.LLMProvider;
import com.zm.kilacraftAI.skills.framework.task.AnalysisSummary;
import com.zm.kilacraftAI.skills.framework.task.TaskPlan;
import com.zm.kilacraftAI.skills.framework.task.TaskStep;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 内置搜索技能没能完成时，是否改由对话模型自带的原生联网搜索处理。
 *
 * @author Zm_Mmm
 * @since 2026-12-17
 */
class AIRequestHandlerNativeSearchTakeoverTest {

    private static final String MODEL = "deepseek-flash";

    @Test
    @DisplayName("只有 web_search 技能、且能力探测确认或正在确认支持时才接管")
    void takesOverOnlyForWebSearchWithSupportedVerdict() {
        GenericLLMProvider provider = mock(GenericLLMProvider.class);

        when(provider.nativeSearchStatus()).thenReturn(new NativeSearchStatus(State.SUPPORTED, MODEL));
        assertTrue(AIRequestHandler.nativeSearchTakesOver("web_search", provider));
        assertFalse(AIRequestHandler.nativeSearchTakesOver("web_fetch", provider));

        when(provider.nativeSearchStatus()).thenReturn(new NativeSearchStatus(State.PROBING, MODEL));
        assertTrue(AIRequestHandler.nativeSearchTakesOver("web_search", provider));
    }

    @Test
    @DisplayName("不支持、未能确认、模型无关时不接管，照旧把技能失败告知玩家")
    void doesNotTakeOverWithoutAVerdict() {
        GenericLLMProvider provider = mock(GenericLLMProvider.class);

        for (State state : new State[]{State.UNSUPPORTED, State.UNKNOWN, State.NOT_APPLICABLE}) {
            when(provider.nativeSearchStatus()).thenReturn(new NativeSearchStatus(state, MODEL));
            assertFalse(AIRequestHandler.nativeSearchTakesOver("web_search", provider), state.name());
        }
    }

    @Test
    @DisplayName("没有提供商或提供商不是通用提供商时不接管")
    void doesNotTakeOverWithoutGenericProvider() {
        assertFalse(AIRequestHandler.nativeSearchTakesOver("web_search", null));
        assertFalse(AIRequestHandler.nativeSearchTakesOver("web_search", mock(LLMProvider.class)));
    }

    @Test
    @DisplayName("任务计划只有一步联网搜索且没成功时接管；搜索成功、多步计划、别的技能都不接管")
    void takesOverForAFailedBareWebSearchPlan() {
        GenericLLMProvider provider = mock(GenericLLMProvider.class);
        when(provider.nativeSearchStatus()).thenReturn(new NativeSearchStatus(State.SUPPORTED, MODEL));

        assertTrue(AIRequestHandler.nativeSearchTakesOver(plan("web_search"), result("FAILURE"), provider));
        assertTrue(AIRequestHandler.nativeSearchTakesOver(plan("web_search"), result("NEED_INFO"), provider), "没成功的都算，不只是失败");
        assertFalse(AIRequestHandler.nativeSearchTakesOver(plan("web_search"), result("SUCCESS"), provider));
        assertFalse(AIRequestHandler.nativeSearchTakesOver(plan("web_fetch"), result("FAILURE"), provider));

        TaskPlan twoSteps = plan("web_search");
        twoSteps.addStep(new TaskStep("step_1", "market_query", "query_price", java.util.Map.of(), java.util.List.of()));
        assertFalse(AIRequestHandler.nativeSearchTakesOver(twoSteps, result("FAILURE"), provider), "多步计划交给裁决与回退逻辑");
        assertFalse(AIRequestHandler.nativeSearchTakesOver(null, result("FAILURE"), provider));
    }

    private static TaskPlan plan(String skill) {
        TaskPlan plan = new TaskPlan("测试目标", null);
        plan.addStep(new TaskStep("step_0", skill, "search", java.util.Map.of(), java.util.List.of()));
        return plan;
    }

    private static AnalysisSummary result(String status) {
        return new AnalysisSummary().addResult("step_0", status, "结果");
    }
}
