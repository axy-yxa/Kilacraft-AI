package com.zm.kilacraftAI.skills.framework.task;

import com.zm.kilacraftAI.i18n.I18nService;
import com.zm.kilacraftAI.skills.framework.EvidenceBudget;
import com.zm.kilacraftAI.skills.framework.SkillResultFormatter;
import lombok.Getter;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 二次分析结果摘要 - 统一单意图和多步骤任务的结构化格式
 *
 * <p>确保不同入口（单意图、多步骤任务）产生的分析摘要格式一致，
 * 便于 LLM 理解和知识库关键词提取</p>
 *
 * <h3>统一格式示例：</h3>
 * <pre>
 * [用户输入]
 * 我手上的东西全球市场有人卖吗？多少钱？
 *
 * [执行结果]
 * - step_1: [SUCCESS] 物品：钻石
 * - step_2: [SUCCESS] 钻石有在售，库存2个
 *
 * [统计] 成功: 2, 失败: 0, 跳过: 0
 * </pre>
 *
 * @author Zm_Mmm
 * @since 2026-04-08
 */
public class AnalysisSummary {

    public static final String MARKER_USER_INPUT = "[用户输入]";
    public static final String MARKER_RECOGNITION = "[识别说明]";
    public static final String MARKER_RESULTS = "[执行结果]";
    public static final String MARKER_STATS = "[统计]";
    public static final String MARKER_TASK_GOAL = "[任务目标]";

    @Getter
    private String userMessage;
    private String taskGoal;
    @Getter
    private String reasoning;
    @Getter
    private final List<StepResult> results = new ArrayList<>();
    private int successCount;
    private int failureCount;
    private int skippedCount;
    private int needInfoCount;

    public AnalysisSummary userMessage(String userMessage) {
        this.userMessage = userMessage;
        return this;
    }

    public AnalysisSummary taskGoal(String taskGoal) {
        this.taskGoal = taskGoal;
        return this;
    }

    /**
     * 注入意图识别理由（LLM reasoning 原文，可说明任务某部分因无对应能力而未达成）。
     * <p>仅非空时输出 [识别说明] 区域。</p>
     */
    public AnalysisSummary reasoning(String reasoning) {
        this.reasoning = reasoning;
        return this;
    }

    /**
     * 添加步骤结果（多步骤任务场景）
     */
    public AnalysisSummary addResult(String stepId, String status, String message) {
        this.results.add(new StepResult(stepId, null, null, null, null, status, message, null));
        return this;
    }

    /**
     * 添加步骤结果（多步骤任务场景，带证据）
     */
    public AnalysisSummary addResult(String stepId, String status, String message, String evidence) {
        this.results.add(new StepResult(stepId, null, null, null, null, status, message, EvidenceBudget.capForStep(evidence)));
        return this;
    }

    /**
     * 添加带步骤元数据的步骤结果（skill/action/实参/轮次）——供裁决输入展示实参与轮次。
     * <p>skill/action/entities 是步骤的<strong>输入实参</strong>（区别于 SkillResult.data 执行结果），
     * 裁决构造 entityOverrides 修正参数时以它们为唯一合法参数名来源，杜绝参数名自造。</p>
     */
    public AnalysisSummary addResult(String stepId, String skill, String action, Map<String, String> entities, Integer round, String status, String message) {
        this.results.add(new StepResult(stepId, skill, action, entities, round, status, message, null));
        return this;
    }

    /**
     * 添加带步骤元数据与证据的步骤结果——证据按 {@link EvidenceBudget#PER_STEP_CAP} 单步封顶，
     * 进提示词时再受全局预算约束（{@code buildPrompt} / 裁决输入组装）。
     */
    public AnalysisSummary addResult(String stepId, String skill, String action, Map<String, String> entities, Integer round, String status, String message, String evidence) {
        this.results.add(new StepResult(stepId, skill, action, entities, round, status, message, EvidenceBudget.capForStep(evidence)));
        return this;
    }

    /**
     * 添加结果（单意图场景，无步骤ID）
     */
    public AnalysisSummary addResult(String status, String message) {
        return addResult(null, status, message);
    }

    /**
     * 设置统计计数（含"需确认"单列）。
     *
     * <p>NEED_INFO 单独计数为"需确认"，不再混入"失败"——避免多步骤中某步暂停等待玩家输入时，
     * 统计行误导 LLM 二次分析为"任务失败"。{@link #buildPrompt()} 仅 {@code needInfo > 0} 时追加"需确认"列。</p>
     *
     * @param success  成功数
     * @param failure  失败数
     * @param skipped  跳过数
     * @param needInfo 需确认（NEED_INFO）数
     * @return this
     */
    public AnalysisSummary statistics(int success, int failure, int skipped, int needInfo) {
        this.successCount = success;
        this.failureCount = failure;
        this.skippedCount = skipped;
        this.needInfoCount = needInfo;
        return this;
    }

    /**
     * 注入事件触发描述（监听/PlayerWatch 主动通知场景）
     * <p>
     * 将事件触发描述作为第一条结果插入到 results 头部，
     * 让 LLM 二次分析时能在 [执行结果] 区域看到事件触发原因，
     *
     * @param eventDescription 事件触发描述
     * @return this
     */
    public AnalysisSummary injectEventTrigger(String eventDescription) {
        if (eventDescription != null && !eventDescription.isEmpty()) {
            this.results.add(0, new StepResult(null, null, null, null, null, "SUCCESS", eventDescription, null));
            this.successCount++;
        }
        return this;
    }

    /**
     * 构建统一的提示词格式（发送给 LLM 二次分析）
     */
    public String buildPrompt() {
        StringBuilder sb = new StringBuilder();

        if (userMessage != null && !userMessage.isEmpty()) {
            sb.append(I18nService.tr(MARKER_USER_INPUT)).append("\n");
            sb.append(userMessage).append("\n\n");
        }

        if (reasoning != null && !reasoning.isEmpty()) {
            sb.append(I18nService.tr(MARKER_RECOGNITION)).append("\n");
            sb.append(reasoning).append("\n\n");
        }

        if (taskGoal != null && !taskGoal.isEmpty()) {
            sb.append(I18nService.tr(MARKER_TASK_GOAL)).append("\n");
            sb.append(taskGoal).append("\n\n");
        }

        sb.append(I18nService.tr(MARKER_RESULTS)).append("\n");
        // 全局证据预算一次分配（与裁决输入同一治理），按步骤序追加
        int[] evidenceShares = EvidenceBudget.allocateShares(results.stream().map(StepResult::evidence).toList());
        for (int i = 0; i < results.size(); i++) {
            StepResult result = results.get(i);
            sb.append("- ");
            if (result.stepId() != null) {
                sb.append(result.stepId()).append(": ");
            }
            sb.append(SkillResultFormatter.toLlmText(result.status(), result.message())).append("\n");
            EvidenceBudget.appendStepEvidence(sb, result.evidence(), evidenceShares[i]);
        }

        sb.append("\n").append(I18nService.tr(MARKER_STATS)).append(" ").append(I18nService.tr("成功")).append(": ").append(successCount).append(", ").append(I18nService.tr("失败")).append(": ").append(failureCount);
        // NEED_INFO 单列为"需确认"（仅 >0 时追加，保持普通场景统计行不变）
        if (needInfoCount > 0) {
            sb.append(", ").append(I18nService.tr("需确认")).append(": ").append(needInfoCount);
        }
        sb.append(", ").append(I18nService.tr("跳过")).append(": ").append(skippedCount);

        return sb.toString();
    }

    /**
     * 步骤结果（skill/action/entities/round 供裁决输入展示，转述提示词不使用；
     * evidence 为单步封顶后的原始证据，进提示词受全局预算约束）
     */
    public record StepResult(String stepId, String skill, String action, Map<String, String> entities, Integer round,
                             String status, String message, String evidence) {
    }
}
