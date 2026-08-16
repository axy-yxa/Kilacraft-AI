package com.zm.kilacraftAI.skills.framework.task;

import lombok.Getter;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 任务计划 - 意图识别的唯一输出格式，承载单步（1 个 step）或多步任务，以及无效判定。
 *
 * <p>1 步即单步任务、N 步即多步任务，走同一条执行链路。{@link #isValid()} 为 false 时表示意图识别判定无效（闲聊/现实话题/技能失败），
 * 由 {@code dispatchIntentResult} 路由到普通 AI 回退。</p>
 *
 * @author Zm_Mmm
 * @since 2026-04-02
 */
@Getter
public class TaskPlan {

    /**
     * 总体目标（从 LLM 识别）
     */
    private final String goal;

    /**
     * 有序的步骤列表
     */
    private final List<TaskStep> steps;

    /**
     * 执行上下文（用于在步骤间传递数据）
     */
    private final Map<String, Object> context;

    /**
     * 识别理由（LLM reasoning 字段原文）。明确说明任务某部分因系统无对应能力而未达成时，
     * 经 {@code AnalysisSummary} 注入二次分析提示词，供二次分析如实转达未执行的部分。
     */
    private final String reasoning;

    /**
     * 是否无效意图（闲聊/现实话题/技能失败）。默认 false。
     */
    private final boolean invalid;

    /**
     * 无效原因（invalid=true 时非空），供回退普通 AI 时注入 [识别说明] 或 [FAILURE]。
     */
    private final String invalidReason;

    /**
     * 区分两类无效：false = 非技能请求（闲聊/现实话题）；true = 技能路径失败（技能名无效/解析失败）。
     * dispatchIntentResult 据此决定注入 [FAILURE]（skillFailed=true）还是 [识别说明]（false）还是裸回退。
     */
    private final boolean skillFailed;

    public TaskPlan(String goal) {
        this(goal, null);
    }

    public TaskPlan(String goal, String reasoning) {
        this(goal, reasoning, false, null, false);
    }

    private TaskPlan(String goal, String reasoning, boolean invalid, String invalidReason, boolean skillFailed) {
        this.goal = goal;
        this.reasoning = reasoning;
        this.steps = new ArrayList<>();
        this.context = new HashMap<>();
        this.invalid = invalid;
        this.invalidReason = invalidReason;
        this.skillFailed = skillFailed;
    }

    /**
     * 创建无效 TaskPlan（skillFailed 区分"闲聊无效"vs"技能失败"）。
     *
     * @param reason      无效原因
     * @param skillFailed true = 技能路径失败（回退时注入 [FAILURE]）；
     *                    false = 非技能请求（回退时按 reasoning 注入 [识别说明] 或裸回退）
     * @param reasoning   LLM reasoning 原文（可为 null）
     */
    public static TaskPlan createInvalid(String reason, boolean skillFailed, String reasoning) {
        return new TaskPlan(null, reasoning, true, reason, skillFailed);
    }

    public void addStep(TaskStep step) {
        this.steps.add(step);
    }

    public int getStepCount() {
        return this.steps.size();
    }

    /**
     * 是否有效任务计划（非无效标记且步骤非空）。
     */
    public boolean isValid() {
        return !invalid && steps != null && !steps.isEmpty();
    }

    public boolean hasDependencies() {
        for (TaskStep step : this.steps) {
            if (!step.getDependsOn().isEmpty()) {
                return true;
            }
        }
        return false;
    }
}
