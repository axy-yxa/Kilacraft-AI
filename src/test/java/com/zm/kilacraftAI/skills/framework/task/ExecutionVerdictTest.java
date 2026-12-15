package com.zm.kilacraftAI.skills.framework.task;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link ExecutionVerdict} record 基本测试。
 *
 * @author Zm_Mmm
 * @since 2026-08-11
 */
class ExecutionVerdictTest {

    @Test
    void done_verdict_has_empty_reruns() {
        ExecutionVerdict verdict = new ExecutionVerdict(
            ExecutionVerdict.VerdictMode.DONE, "需求已满足", List.of(), List.of());

        assertEquals(ExecutionVerdict.VerdictMode.DONE, verdict.mode());
        assertEquals("需求已满足", verdict.reasoning());
        assertTrue(verdict.reruns().isEmpty());
    }

    @Test
    void retry_verdict_carries_rerun_instructions() {
        var rerun = new ExecutionVerdict.RerunInstruction(
            "step_0_r1", "step_0", Map.of("query", "新关键词"), "改用全称重搜");
        ExecutionVerdict verdict = new ExecutionVerdict(
            ExecutionVerdict.VerdictMode.RETRY, "结果与问题无关", List.of(rerun), List.of());

        assertEquals(ExecutionVerdict.VerdictMode.RETRY, verdict.mode());
        assertEquals(1, verdict.reruns().size());

        ExecutionVerdict.RerunInstruction first = verdict.reruns().get(0);
        assertEquals("step_0_r1", first.newStepId());
        assertEquals("step_0", first.originStepId());
        assertEquals("新关键词", first.entityOverrides().get("query"));
        assertEquals("改用全称重搜", first.reason());
    }

    @Test
    void verdict_mode_has_four_values() {
        ExecutionVerdict.VerdictMode[] values = ExecutionVerdict.VerdictMode.values();

        assertEquals(4, values.length);
        assertEquals(ExecutionVerdict.VerdictMode.DONE, ExecutionVerdict.VerdictMode.valueOf("DONE"));
        assertEquals(ExecutionVerdict.VerdictMode.RETRY, ExecutionVerdict.VerdictMode.valueOf("RETRY"));
        assertEquals(ExecutionVerdict.VerdictMode.REPLAN, ExecutionVerdict.VerdictMode.valueOf("REPLAN"));
        assertEquals(ExecutionVerdict.VerdictMode.FALLBACK, ExecutionVerdict.VerdictMode.valueOf("FALLBACK"));
    }
}
