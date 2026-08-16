package com.zm.kilacraftAI.skills.framework.task;

import java.util.List;
import java.util.Map;

/**
 * 裁决调用的输出——对一轮任务执行结果的需求满足度判定。
 *
 * <p>判定覆盖两个维度：结构性（步骤状态）与语义性（结果能否回答玩家问题）。
 * mode=RETRY 时携带 reruns 接回执行器；mode=REPLAN/FALLBACK/DONE 时 reruns 为空。
 * committed 携带裁决标注的不可逆操作 stepId，供代码层固化防重复。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-11
 */
public record ExecutionVerdict(VerdictMode mode, String reasoning, List<RerunInstruction> reruns,
                               List<String> committed) {

    public enum VerdictMode {DONE, RETRY, REPLAN, FALLBACK}

    /**
     * 单条重跑指令：用全新 stepId 重新执行原步骤的技能与动作，仅修正参数。
     */
    public record RerunInstruction(String newStepId, String originStepId, Map<String, String> entityOverrides,
                                   String reason) {
    }
}
