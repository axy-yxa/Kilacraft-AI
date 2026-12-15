package com.zm.kilacraftAI.skills.framework.task;

import com.zm.kilacraftAI.skills.framework.SkillResult;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link CumulativeResults} 单元测试——结果累积 + committed 操作签名固化。
 *
 * @author Zm_Mmm
 * @since 2026-08-11
 */
class CumulativeResultsTest {

    private TaskPlan planWithStep(String id, String skill, String action, Map<String, String> entities) {
        TaskPlan plan = new TaskPlan("goal", null);
        plan.addStep(new TaskStep(id, skill, action, entities, List.of()));
        return plan;
    }

    @Test
    void mergeRound_accumulates_results() {
        TaskPlan plan = planWithStep("step_0", "market_action", "transfer_money", Map.of("amount", "500"));
        plan.getContext().put("step_0", SkillResult.success("转账成功"));

        CumulativeResults cumulative = new CumulativeResults();
        cumulative.mergeRound(plan, 1);

        SkillResult r = cumulative.get("step_0");
        assertNotNull(r);
        assertTrue(r.isSuccess());
        assertEquals("转账成功", r.getMessage());
        assertEquals(1, cumulative.getStep("step_0").round());
    }

    @Test
    void mergeRound_overwrites_same_stepId() {
        CumulativeResults cumulative = new CumulativeResults();

        TaskPlan plan1 = planWithStep("step_0", "web_search", "search", Map.of("query", "A"));
        plan1.getContext().put("step_0", SkillResult.success("结果A"));
        cumulative.mergeRound(plan1, 1);

        TaskPlan plan2 = planWithStep("step_0_r1", "web_search", "search", Map.of("query", "B"));
        plan2.getContext().put("step_0_r1", SkillResult.success("结果B"));
        cumulative.mergeRound(plan2, 2);

        assertEquals("结果A", cumulative.get("step_0").getMessage());
        assertEquals("结果B", cumulative.get("step_0_r1").getMessage());
        assertEquals(2, cumulative.getAllResults().size());
        assertEquals(1, cumulative.getStep("step_0").round());
        assertEquals(2, cumulative.getStep("step_0_r1").round());
    }

    @Test
    void commit_then_isCommitted_matches_same_signature() {
        TaskPlan plan = planWithStep("step_0", "market_action", "transfer_money", Map.of("amount", "500", "target", "Steve"));
        plan.getContext().put("step_0", SkillResult.success("转账成功"));

        CumulativeResults cumulative = new CumulativeResults();
        cumulative.recordResolvedEntities("step_0", plan.getSteps().get(0).getEntities());
        cumulative.commit(plan, List.of("step_0"));

        assertTrue(cumulative.isCommitted("market_action", "transfer_money", Map.of("amount", "500", "target", "Steve")));
    }

    @Test
    void commit_not_match_different_entities() {
        TaskPlan plan = planWithStep("step_0", "market_action", "transfer_money", Map.of("amount", "500"));
        CumulativeResults cumulative = new CumulativeResults();
        cumulative.recordResolvedEntities("step_0", plan.getSteps().get(0).getEntities());
        cumulative.commit(plan, List.of("step_0"));

        // 不同金额 = 不同签名 → 不固化
        assertFalse(cumulative.isCommitted("market_action", "transfer_money", Map.of("amount", "200")));
    }

    @Test
    void commit_not_match_query_steps_not_committed() {
        TaskPlan plan = planWithStep("step_0", "web_search", "search", Map.of("query", "MC"));
        CumulativeResults cumulative = new CumulativeResults();
        // 查询型步骤裁决不标 committed → 不固化
        cumulative.commit(plan, List.of());
        assertFalse(cumulative.isCommitted("web_search", "search", Map.of("query", "MC")));
    }

    @Test
    void commit_ignores_unknown_stepIds() {
        TaskPlan plan = planWithStep("step_0", "market_action", "transfer_money", Map.of("amount", "500"));
        CumulativeResults cumulative = new CumulativeResults();
        cumulative.commit(plan, List.of("step_999"));  // 不存在的 stepId
        assertFalse(cumulative.isCommitted("market_action", "transfer_money", Map.of("amount", "500")));
    }

    @Test
    void entities_order_insensitive_signature() {
        TaskPlan plan = planWithStep("step_0", "market_action", "transfer_money", Map.of("amount", "500", "target", "Steve"));
        CumulativeResults cumulative = new CumulativeResults();
        cumulative.recordResolvedEntities("step_0", plan.getSteps().get(0).getEntities());
        cumulative.commit(plan, List.of("step_0"));

        // Map 顺序无关——不同插入顺序同签名
        assertTrue(cumulative.isCommitted("market_action", "transfer_money", Map.of("target", "Steve", "amount", "500")));
    }

    @Test
    void get_missing_returns_null() {
        CumulativeResults cumulative = new CumulativeResults();
        assertNull(cumulative.get("step_0"));
    }
}
