package com.zm.kilacraftAI.skills.framework.task;

import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.service.lifecycle.CommittedActionCache;
import com.zm.kilacraftAI.skills.framework.SkillResult;

import java.util.*;
import java.util.stream.Collectors;

/**
 * 跨轮次累积的步骤结果。承载两类职责：
 * <ol>
 *   <li>结果累积：供裁决看全部步骤结果（当前轮 + 前轮累积）+ 供 RETRY 修订 plan 的占位符解析复用前轮数据</li>
 *   <li>操作签名固化：裁决 committed 标注的不可逆操作步骤存入固化区，后续轮执行时查签名跳过防重复</li>
 * </ol>
 *
 * <p>操作签名 = skill + action + entities(TreeMap 排序拼接)。签名基于<strong>解析后的实体参数</strong>
 * （TaskExecutor 执行时经 {@link #recordResolvedEntities} 记录）——占位符在规划期是 {@code {step_X.field}}，
 * 执行期才解析为具体值；若用原始占位符算签名，REPLAN 后 LLM 写具体值会签名失配、固化保护失效。
 * 查询型步骤裁决不标 committed → 不固化 → 可重新执行。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-11
 */
public class CumulativeResults {

    /**
     * 玩家 ID（非 null 时 committed 签名委托 {@link CommittedActionCache} 跨请求；null 时纯请求内局部）
     */
    private final UUID playerId;
    /**
     * 会话 ID（committed 签名跨请求缓存的会话维度键；0 = 无会话上下文）
     */
    private final long sessionId;
    private final Map<String, SkillResult> results = new LinkedHashMap<>();
    /**
     * stepId → 执行时的解析后 entities（占位符已求值）
     */
    private final Map<String, Map<String, String>> resolvedEntities = new LinkedHashMap<>();
    /**
     * 操作签名 → 固化步骤 stepId（防重复跳过查询）
     */
    private final Map<String, String> committedSignatures = new LinkedHashMap<>();
    /**
     * 操作签名 → 固化步骤的前轮结果（供依赖步骤占位符解析复用）
     */
    private final Map<String, SkillResult> committedResults = new LinkedHashMap<>();
    /**
     * stepId → 步骤信息（跨轮 RETRY 时 originStepId 可能指向更早轮的 step，供 buildRetryPlan 回溯）
     */
    private final Map<String, StepInfo> stepIndex = new LinkedHashMap<>();

    /**
     * 无参构造（playerId=null，纯请求内局部 committed）
     */
    public CumulativeResults() {
        this(null, 0);
    }

    /**
     * 带 playerId 构造（committed 签名委托 {@link CommittedActionCache} 跨请求）
     */
    public CumulativeResults(UUID playerId, long sessionId) {
        this.playerId = playerId;
        this.sessionId = sessionId;
    }

    /**
     * 步骤信息（skill/action/原始 entities/执行轮次），供跨轮 RETRY 的 originStepId 回溯与裁决输入的轮次标注。
     */
    public record StepInfo(String skillName, String action, Map<String, String> entities, int round) {
    }

    /**
     * 合并一轮执行结果（新结果覆盖同 stepId），并登记步骤索引（含本轮轮次）。
     *
     * @param round 本轮轮次（1 起算）
     */
    public void mergeRound(TaskPlan plan, int round) {
        plan.getContext().forEach((k, v) -> {
            if (v instanceof SkillResult sr) {
                results.put(k, sr);
            }
        });
        for (TaskStep s : plan.getSteps()) {
            stepIndex.put(s.getId(), new StepInfo(s.getSkillName(), s.getAction(), s.getEntities(), round));
        }
    }

    /**
     * 按 stepId 取步骤信息（可能来自更早轮，供 buildRetryPlan 跨轮回溯 origin）。
     */
    public StepInfo getStep(String stepId) {
        return stepIndex.get(stepId);
    }

    /**
     * 记录某步骤执行时的解析后 entities（TaskExecutor 在执行前调用，供 commit 算真实签名）。
     */
    public void recordResolvedEntities(String stepId, Map<String, String> entities) {
        resolvedEntities.put(stepId, entities != null ? entities : Map.of());
    }

    /**
     * 把裁决 committed 标注的 stepId 对应的操作签名存入固化区（用解析后 entities 算签名）。
     * stepId 可能指向更早轮的步骤（裁决看到的是跨轮合并结果）——当前 plan 找不到时回退累积索引。
     */
    public void commit(TaskPlan plan, List<String> committedStepIds) {
        if (committedStepIds == null || committedStepIds.isEmpty()) return;
        for (String stepId : committedStepIds) {
            if (stepId == null) continue;
            TaskStep step = plan.getSteps().stream().filter(s -> s.getId().equals(stepId)).findFirst().orElse(null);
            if (step == null) {
                // 跨轮回溯：committed 可能引用前轮 step（裁决输入是合并后视图）
                StepInfo info = stepIndex.get(stepId);
                if (info == null || !resolvedEntities.containsKey(stepId)) continue;
                String sig = operationSignature(info.skillName(), info.action(), resolvedEntities.get(stepId));
                committedSignatures.put(sig, stepId);
                CommittedActionCache.getInstance().commit(playerId, sessionId, sig);
                PluginLoggerUtil.debug("ReAct闭环", "固化操作签名 {}（步骤 {}）", sig, stepId);
                SkillResult r = results.get(stepId);
                if (r != null) committedResults.put(sig, r);
                continue;
            }
            if (!resolvedEntities.containsKey(step.getId())) {
                // 该步骤本轮未执行（被跳过）——无真实解析参数，不入固化区（防垃圾签名）
                continue;
            }
            String sig = operationSignature(step.getSkillName(), step.getAction(), resolvedEntities.get(step.getId()));
            committedSignatures.put(sig, step.getId());
            CommittedActionCache.getInstance().commit(playerId, sessionId, sig);
            PluginLoggerUtil.debug("ReAct闭环", "固化操作签名 {}（步骤 {}）", sig, step.getId());
            Object r = plan.getContext().get(step.getId());
            if (r instanceof SkillResult sr) {
                committedResults.put(sig, sr);
            }
        }
    }

    /**
     * 查某步骤是否已固化（TaskExecutor 执行前用解析后 entities 调用，命中则跳过防重复）。
     * 查请求内局部签名 + 跨请求缓存（playerId 非 null 时）。
     */
    public boolean isCommitted(String skill, String action, Map<String, String> entities) {
        String sig = operationSignature(skill, action, entities);
        return committedSignatures.containsKey(sig) || CommittedActionCache.getInstance().isCommitted(playerId, sessionId, sig);
    }

    /**
     * 取固化步骤的前轮结果（供 TaskExecutor 跳过时放入 plan.context，让依赖步骤占位符可解析）。
     */
    public SkillResult getCommittedResult(String skill, String action, Map<String, String> entities) {
        return committedResults.get(operationSignature(skill, action, entities));
    }

    /**
     * 取某步骤的累积结果（供占位符解析复用）。
     */
    public SkillResult get(String stepId) {
        return results.get(stepId);
    }

    /**
     * 获取所有累积结果（供裁决看跨轮全部步骤）。
     */
    public Collection<SkillResult> getAllResults() {
        return Collections.unmodifiableCollection(results.values());
    }

    /**
     * 获取带 stepId 的完整累积映射（供跨轮结果合并：裁决/终态 summary 需含前轮成果）。
     */
    public Map<String, SkillResult> getAllResultsWithStepIds() {
        return Collections.unmodifiableMap(results);
    }

    private static String operationSignature(String skill, String action, Map<String, String> entities) {
        TreeMap<String, String> sorted = new TreeMap<>(entities != null ? entities : Map.of());
        return skill + "|" + action + "|" + sorted.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue()).collect(Collectors.joining(","));
    }
}
