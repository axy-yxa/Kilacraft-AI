package com.zm.kilacraftAI.skills.framework.task;

import com.zm.kilacraftAI.skills.framework.SkillContext;
import com.zm.kilacraftAI.skills.framework.SkillResult;
import com.zm.kilacraftAI.skills.framework.SkillResultFormatter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * TaskExecutor 单元测试（流程驱动 F3：拓扑排序 + 字段路径解析）。
 *
 * <p>纯逻辑 Tier 1，零 Mock。通过反射调用 private 方法，不修改生产代码。</p>
 *
 * @author Zm_Mmm
 * @since 2026-06-16
 */
class TaskExecutorTest {

    private final TaskExecutor executor = new TaskExecutor(null);

    private List<TaskStep> topoSort(TaskPlan plan) throws Exception {
        Method m = TaskExecutor.class.getDeclaredMethod("topologicalSort", TaskPlan.class);
        m.setAccessible(true);
        @SuppressWarnings("unchecked")
        List<TaskStep> result = (List<TaskStep>) m.invoke(executor, plan);
        return result;
    }

    private Object resolveFieldPath(Map<String, Object> data, String path) throws Exception {
        Method m = TaskExecutor.class.getDeclaredMethod("resolveFieldPath", Map.class, String.class);
        m.setAccessible(true);
        return m.invoke(executor, data, path);
    }

    private TaskStep step(String id, String... dependsOn) {
        return new TaskStep(id, "bukkit", "get", new HashMap<>(), Arrays.asList(dependsOn));
    }

    // ========== topologicalSort ==========

    @Test
    @DisplayName("无依赖：保持添加顺序")
    void noDependencies() throws Exception {
        TaskPlan plan = new TaskPlan("t");
        plan.addStep(step("A"));
        plan.addStep(step("B"));
        plan.addStep(step("C"));
        List<TaskStep> sorted = topoSort(plan);
        assertEquals(3, sorted.size());
        assertEquals("A", sorted.get(0).getId());
        assertEquals("B", sorted.get(1).getId());
        assertEquals("C", sorted.get(2).getId());
    }

    @Test
    @DisplayName("链式依赖 C→B→A")
    void chainDependency() throws Exception {
        TaskPlan plan = new TaskPlan("t");
        plan.addStep(step("A", "B"));    // A depends on B
        plan.addStep(step("B", "C"));    // B depends on C
        plan.addStep(step("C"));         // C no deps
        List<TaskStep> sorted = topoSort(plan);
        assertEquals(3, sorted.size());
        int posC = sorted.stream().map(TaskStep::getId).toList().indexOf("C");
        int posB = sorted.stream().map(TaskStep::getId).toList().indexOf("B");
        int posA = sorted.stream().map(TaskStep::getId).toList().indexOf("A");
        assertTrue(posC < posB, "C 应在 B 之前");
        assertTrue(posB < posA, "B 应在 A 之前");
    }

    @Test
    @DisplayName("菱形依赖：D 依赖 B和C，B、C 独立")
    void diamondDependency() throws Exception {
        TaskPlan plan = new TaskPlan("t");
        plan.addStep(step("D", "B", "C"));
        plan.addStep(step("B"));
        plan.addStep(step("C"));
        List<TaskStep> sorted = topoSort(plan);
        assertEquals(3, sorted.size());
        int posD = sorted.stream().map(TaskStep::getId).toList().indexOf("D");
        int posB = sorted.stream().map(TaskStep::getId).toList().indexOf("B");
        int posC = sorted.stream().map(TaskStep::getId).toList().indexOf("C");
        assertTrue(posB < posD, "B 应在 D 之前");
        assertTrue(posC < posD, "C 应在 D 之前");
    }

    @Test
    @DisplayName("两步链：A→B，无独立步骤")
    void twoStepChain() throws Exception {
        TaskPlan plan = new TaskPlan("t");
        plan.addStep(step("A", "B"));
        plan.addStep(step("B"));
        List<TaskStep> sorted = topoSort(plan);
        assertEquals(2, sorted.size());
        assertEquals("B", sorted.get(0).getId());
        assertEquals("A", sorted.get(1).getId());
    }

    @Test
    @DisplayName("自环：A→A → 检测到循环，返回 null")
    void selfCycle() throws Exception {
        TaskPlan plan = new TaskPlan("t");
        plan.addStep(step("A", "A"));
        assertNull(topoSort(plan));
    }

    @Test
    @DisplayName("两节点环：A→B, B→A → null")
    void twoNodeCycle() throws Exception {
        TaskPlan plan = new TaskPlan("t");
        plan.addStep(step("A", "B"));
        plan.addStep(step("B", "A"));
        assertNull(topoSort(plan));
    }

    @Test
    @DisplayName("三方环：A→B, B→C, C→A → null")
    void threeNodeCycle() throws Exception {
        TaskPlan plan = new TaskPlan("t");
        plan.addStep(step("A", "B"));
        plan.addStep(step("B", "C"));
        plan.addStep(step("C", "A"));
        assertNull(topoSort(plan));
    }

    @Test
    @DisplayName("缺失依赖（不存在 ID）→ 静默跳过，正常排序")
    void missingDependencySkipped() throws Exception {
        TaskPlan plan = new TaskPlan("t");
        plan.addStep(step("A", "GHOST")); // GHOST 不存在于 stepMap
        plan.addStep(step("B"));
        List<TaskStep> sorted = topoSort(plan);
        assertNotNull(sorted);
        assertEquals(2, sorted.size());
    }

    @Test
    @DisplayName("单步骤 + 空计划")
    void singleAndEmpty() throws Exception {
        TaskPlan plan = new TaskPlan("t");
        plan.addStep(step("X"));
        List<TaskStep> sorted = topoSort(plan);
        assertEquals(1, sorted.size());
        assertEquals("X", sorted.get(0).getId());
        // 空计划
        assertNotNull(topoSort(new TaskPlan("empty")));
    }

    // ========== resolveFieldPath ==========

    @Test
    @DisplayName("简单键")
    void simpleKey() throws Exception {
        assertEquals("val", resolveFieldPath(Map.of("x", "val"), "x"));
    }

    @Test
    @DisplayName("嵌套路径 a.b")
    void nestedPath() throws Exception {
        Map<String, Object> data = Map.of("a", Map.of("b", 42));
        assertEquals(42, resolveFieldPath(data, "a.b"));
    }

    @Test
    @DisplayName("数组索引 items[1].name")
    void arrayIndex() throws Exception {
        Map<String, Object> data = Map.of("items", List.of(
            Map.of("name", "A"), Map.of("name", "B"), Map.of("name", "C")));
        assertEquals("B", resolveFieldPath(data, "items[1].name"));
    }

    @Test
    @DisplayName("数组越界 → null")
    void arrayOutOfBounds() throws Exception {
        Map<String, Object> data = Map.of("items", List.of("x"));
        assertNull(resolveFieldPath(data, "items[99]"));
    }

    @Test
    @DisplayName("不存在的键 → null")
    void missingKey() throws Exception {
        assertNull(resolveFieldPath(Map.of("a", 1), "b"));
    }

    @Test
    @DisplayName("中间非 Map → null")
    void intermediateNotMap() throws Exception {
        Map<String, Object> data = Map.of("a", 1);
        assertNull(resolveFieldPath(data, "a.b"));
    }

    @Test
    @DisplayName("对非 List 做数组访问 → null")
    void arrayOnNonList() throws Exception {
        Map<String, Object> data = Map.of("a", "not_a_list");
        assertNull(resolveFieldPath(data, "a[0]"));
    }

    @Test
    @DisplayName("null data → null")
    void nullData() throws Exception {
        assertNull(resolveFieldPath(null, "a"));
    }

    // ========== resolvePlaceholders ==========

    private PlaceholderResolveResult resolvePlaceholders(String value, TaskPlan plan) throws Exception {
        Method m = TaskExecutor.class.getDeclaredMethod("resolvePlaceholders", String.class, TaskPlan.class, CumulativeResults.class);
        m.setAccessible(true);
        return (PlaceholderResolveResult) m.invoke(executor, value, plan, null);
    }

    /** 在 plan.context 中放入一个成功执行的步骤结果(带 data Map) */
    private void putStepResult(TaskPlan plan, String stepId, Map<String, Object> data) {
        plan.getContext().put(stepId, new SkillResult(true, "ok", data));
    }

    @Test
    @DisplayName("null 值 → 原样返回")
    void nullValue() throws Exception {
        PlaceholderResolveResult r = resolvePlaceholders(null, new TaskPlan("t"));
        assertFalse(r.isFailed());
        assertNull(r.getResolvedValue());
    }

    @Test
    @DisplayName("无花括号 → 原样返回")
    void noBraces() throws Exception {
        PlaceholderResolveResult r = resolvePlaceholders("hello world", new TaskPlan("t"));
        assertFalse(r.isFailed());
        assertEquals("hello world", r.getResolvedValue());
    }

    @Test
    @DisplayName("单个占位符 → 正确替换")
    void singlePlaceholder() throws Exception {
        TaskPlan plan = new TaskPlan("t");
        putStepResult(plan, "step_1", Map.of("name", "Diamond"));

        PlaceholderResolveResult r = resolvePlaceholders("物品: {step_1.name}", plan);
        assertFalse(r.isFailed());
        assertEquals("物品: Diamond", r.getResolvedValue());
    }

    @Test
    @DisplayName("多个占位符 → 全部替换")
    void multiplePlaceholders() throws Exception {
        TaskPlan plan = new TaskPlan("t");
        putStepResult(plan, "step_1", Map.of("name", "Diamond"));
        putStepResult(plan, "step_2", Map.of("price", "10.5"));

        PlaceholderResolveResult r = resolvePlaceholders("{step_1.name} 售价 {step_2.price}", plan);
        assertFalse(r.isFailed());
        assertEquals("Diamond 售价 10.5", r.getResolvedValue());
    }

    @Test
    @DisplayName("数组索引占位符 → {step_1.items[0].name}")
    void arrayIndexPlaceholder() throws Exception {
        TaskPlan plan = new TaskPlan("t");
        List<Map<String, Object>> items = List.of(Map.of("name", "Iron"), Map.of("name", "Gold"));
        putStepResult(plan, "step_1", Map.of("items", items));

        PlaceholderResolveResult r = resolvePlaceholders("第一个: {step_1.items[0].name}, 第二个: {step_1.items[1].name}", plan);
        assertFalse(r.isFailed());
        assertEquals("第一个: Iron, 第二个: Gold", r.getResolvedValue());
    }

    @Test
    @DisplayName("步骤结果不是 SkillResult → 失败")
    void strictStepNotSkillResult() throws Exception {
        TaskPlan plan = new TaskPlan("t");
        plan.getContext().put("step_1", "just a string, not SkillResult");

        PlaceholderResolveResult r = resolvePlaceholders("{step_1.field}", plan);
        assertTrue(r.isFailed());
        assertNotNull(r.getFailedPlaceholder());
    }

    @Test
    @DisplayName("data 不是 Map → 失败")
    void strictDataNotMap() throws Exception {
        TaskPlan plan = new TaskPlan("t");
        plan.getContext().put("step_1", new SkillResult(true, "ok", "not a map"));

        PlaceholderResolveResult r = resolvePlaceholders("{step_1.field}", plan);
        assertTrue(r.isFailed());
    }

    @Test
    @DisplayName("字段路径不存在 → 失败")
    void strictFieldNotFound() throws Exception {
        TaskPlan plan = new TaskPlan("t");
        putStepResult(plan, "step_1", Map.of("name", "Diamond"));

        PlaceholderResolveResult r = resolvePlaceholders("{step_1.nonexistent}", plan);
        assertTrue(r.isFailed());
    }

    @Test
    @DisplayName("占位符无法解析 → 失败（不存在宽松保留）")
    void unresolvedPlaceholderFails() throws Exception {
        TaskPlan plan = new TaskPlan("t");
        // 不放入 step_1，触发解析失败

        PlaceholderResolveResult r = resolvePlaceholders("值: {step_1.result}", plan);
        assertTrue(r.isFailed());
        assertNotNull(r.getFailedPlaceholder());
    }

    @Test
    @DisplayName("部分占位符无法解析 → 整体失败")
    void partialUnresolvedFails() throws Exception {
        TaskPlan plan = new TaskPlan("t");
        putStepResult(plan, "step_1", Map.of("name", "Diamond"));
        // step_2 不存在 → 整体失败

        PlaceholderResolveResult r = resolvePlaceholders("{step_1.name} 和 {step_2.result}", plan);
        assertTrue(r.isFailed());
    }

    @Test
    @DisplayName("算术求值：占位符替换后自动执行（{step_1.price}/2）")
    void arithmeticAfterResolution() throws Exception {
        TaskPlan plan = new TaskPlan("t");
        putStepResult(plan, "step_1", Map.of("price", "10"));

        PlaceholderResolveResult r = resolvePlaceholders("{step_1.price}/2", plan);
        assertFalse(r.isFailed());
        assertEquals("5", r.getResolvedValue());
    }

    @Test
    @DisplayName("无花括号的纯算术不经过占位符路径 → 原样返回（算术仅在后处理阶段触发）")
    void plainArithmeticNotProcessedByResolver() throws Exception {
        // resolvePlaceholders 的算术求值仅在占位符替换后触发,
        // 不含占位符的输入走快速返回不进入算术处理
        PlaceholderResolveResult r = resolvePlaceholders("5+3", new TaskPlan("t"));
        assertFalse(r.isFailed());
        assertEquals("5+3", r.getResolvedValue());
    }

    // ========== checkDependencies ==========

    private String checkDependencies(TaskPlan plan, TaskStep step) throws Exception {
        Method m = TaskExecutor.class.getDeclaredMethod("checkDependencies", TaskPlan.class, TaskStep.class);
        m.setAccessible(true);
        return (String) m.invoke(executor, plan, step);
    }

    @Test
    @DisplayName("无依赖 → null")
    void noDeps() throws Exception {
        assertNull(checkDependencies(new TaskPlan("t"), step("A")));
    }

    @Test
    @DisplayName("所有依赖满足 → null")
    void allDepsSatisfied() throws Exception {
        TaskPlan plan = new TaskPlan("t");
        plan.getContext().put("step_1", SkillResult.success("done"));
        plan.getContext().put("step_2", SkillResult.success("done"));

        assertNull(checkDependencies(plan, step("A", "step_1", "step_2")));
    }

    @Test
    @DisplayName("依赖步骤未执行 → 返回错误信息")
    void depNotExecuted() throws Exception {
        TaskPlan plan = new TaskPlan("t");
        // step_1 不在 context 中
        String error = checkDependencies(plan, step("A", "step_1"));
        assertNotNull(error);
        assertTrue(error.contains("step_1"), "错误信息应包含缺失的步骤名");
    }

    @Test
    @DisplayName("依赖步骤执行失败 → 返回错误信息")
    void depFailed() throws Exception {
        TaskPlan plan = new TaskPlan("t");
        plan.getContext().put("step_1", SkillResult.failure("出错了"));

        String error = checkDependencies(plan, step("A", "step_1"));
        assertNotNull(error);
        assertTrue(error.contains("step_1"), "错误信息应包含失败的步骤名");
    }

    @Test
    @DisplayName("依赖步骤为 null（context 存在 key 但值为 null） → 返回错误信息")
    void depNull() throws Exception {
        TaskPlan plan = new TaskPlan("t");
        plan.getContext().put("step_1", null);

        String error = checkDependencies(plan, step("A", "step_1"));
        assertNotNull(error);
        assertTrue(error.contains("step_1"), "context.get 返回 null 视为未执行");
    }

    // ========== synthesizeResults (通过 CompletableFuture 同步获取) ==========

    /** 在 summary.results 中按 stepId 查找状态，未找到时 fail */
    private String statusOf(AnalysisSummary summary, String stepId) {
        return summary.getResults().stream()
            .filter(r -> stepId.equals(r.stepId()))
            .findFirst()
            .orElseThrow(() -> new AssertionError("step " + stepId + " not in results"))
            .status();
    }

    @Test
    @DisplayName("全部成功 → SUCCESS 分类")
    void allSuccess() throws Exception {
        TaskPlan plan = new TaskPlan("test goal");
        plan.getContext().put("step_1", SkillResult.success("数据查询完成"));
        plan.getContext().put("step_2", SkillResult.success("计算完成"));

        AnalysisSummary summary = executor.synthesizeResults(plan, null, "用户输入").get();
        assertEquals(2, summary.getResults().size());
        assertEquals("SUCCESS", statusOf(summary, "step_1"));
        assertEquals("SUCCESS", statusOf(summary, "step_2"));
    }

    @Test
    @DisplayName("skipped() 结果 → SKIPPED（依赖未满足）")
    void dependencyFailureMarkedAsSkipped() throws Exception {
        TaskPlan plan = new TaskPlan("t");
        plan.getContext().put("step_1", SkillResult.success("ok"));
        plan.getContext().put("step_2", SkillResultFormatter.skipped("依赖未满足：step_1 执行失败"));

        AnalysisSummary summary = executor.synthesizeResults(plan, null, "msg").get();
        assertEquals(2, summary.getResults().size());
        assertEquals("SUCCESS", statusOf(summary, "step_1"));
        assertEquals("SKIPPED", statusOf(summary, "step_2"));
    }

    @Test
    @DisplayName("skipped() 结果 → SKIPPED（参数解析失败）")
    void paramFailureMarkedAsSkipped() throws Exception {
        TaskPlan plan = new TaskPlan("t");
        plan.getContext().put("step_1", SkillResultFormatter.skipped("参数解析失败：找不到 item_name"));

        AnalysisSummary summary = executor.synthesizeResults(plan, null, "msg").get();
        assertEquals("SKIPPED", statusOf(summary, "step_1"));
    }

    @Test
    @DisplayName("普通失败 → FAILURE")
    void regularFailure() throws Exception {
        TaskPlan plan = new TaskPlan("t");
        plan.getContext().put("step_1", SkillResult.failure("技能执行异常"));

        AnalysisSummary summary = executor.synthesizeResults(plan, null, "msg").get();
        assertEquals("FAILURE", statusOf(summary, "step_1"));
    }

    @Test
    @DisplayName("混合场景：SUCCESS + FAILURE + SKIPPED → 均正确分类")
    void mixedResults() throws Exception {
        TaskPlan plan = new TaskPlan("复杂任务");
        plan.getContext().put("step_1", SkillResult.success("余额查询成功"));
        plan.getContext().put("step_2", SkillResult.failure("网络超时"));
        plan.getContext().put("step_3", SkillResultFormatter.skipped("依赖未满足：step_2"));

        AnalysisSummary summary = executor.synthesizeResults(plan, null, "检查余额").get();
        assertEquals(3, summary.getResults().size());
        assertEquals("SUCCESS", statusOf(summary, "step_1"));
        assertEquals("FAILURE", statusOf(summary, "step_2"));
        assertEquals("SKIPPED", statusOf(summary, "step_3"));
    }

    @Test
    @DisplayName("空 context → 空 results")
    void emptyContext() throws Exception {
        AnalysisSummary summary = executor.synthesizeResults(new TaskPlan("t"), null, null).get();
        assertTrue(summary.getResults().isEmpty());
    }

    // ========== buildStepContext ==========

    private BuildContextResult buildStepContext(TaskStep step, TaskPlan plan, SkillContext baseContext) throws Exception {
        Method m = TaskExecutor.class.getDeclaredMethod("buildStepContext", TaskStep.class, TaskPlan.class, SkillContext.class, CumulativeResults.class);
        m.setAccessible(true);
        return (BuildContextResult) m.invoke(executor, step, plan, baseContext, null);
    }

    private TaskStep stepWithEntities(String id, Map<String, String> entities, String... dependsOn) {
        return new TaskStep(id, "test_skill", "test_action", entities, Arrays.asList(dependsOn));
    }

    @Test
    @DisplayName("普通 entity → strict 模式，占位符成功解析")
    void buildStepContextStrictSuccess() throws Exception {
        TaskPlan plan = new TaskPlan("t");
        putStepResult(plan, "step_1", Map.of("name", "Diamond"));

        Map<String, String> entities = new HashMap<>();
        entities.put("item", "{step_1.name}");
        TaskStep step = stepWithEntities("step_2", entities);
        SkillContext baseCtx = new SkillContext(null, "action", Map.of());

        BuildContextResult r = buildStepContext(step, plan, baseCtx);
        assertFalse(r.isFailed());
        assertEquals("Diamond", r.getContext().getEntities().get("item"));
    }

    @Test
    @DisplayName("strict 模式 + 占位符解析失败 → build 失败")
    void buildStepContextStrictFailure() throws Exception {
        TaskPlan plan = new TaskPlan("t");
        // step_1 不在 context 中

        Map<String, String> entities = new HashMap<>();
        entities.put("item", "{step_1.missing}"); // won't resolve
        TaskStep step = stepWithEntities("step_2", entities);
        SkillContext baseCtx = new SkillContext(null, "action", Map.of());

        BuildContextResult r = buildStepContext(step, plan, baseCtx);
        assertTrue(r.isFailed());
        assertNotNull(r.getErrorMessage());
    }

    @Test
    @DisplayName("任一 entity 占位符解析失败 → 整步 build 失败")
    void buildStepContextAnyEntityFailureFailsStep() throws Exception {
        TaskPlan plan = new TaskPlan("t");
        putStepResult(plan, "step_1", Map.of("name", "Diamond"));

        Map<String, String> entities = new HashMap<>();
        entities.put("item", "{step_1.name}"); // 可解析
        entities.put("other", "{step_2.field}"); // step_2 尚未执行，无法解析
        TaskStep step = stepWithEntities("step_2", entities);
        SkillContext baseCtx = new SkillContext(null, "action", Map.of());

        BuildContextResult r = buildStepContext(step, plan, baseCtx);
        assertTrue(r.isFailed(), "存在无法解析的占位符应使整步失败");
        assertNotNull(r.getErrorMessage());
    }

    @Test
    @DisplayName("取消（STOP 落在等待型技能期间）→ 步骤链短路，后续步骤不执行")
    void cancelledGenerationSkipsRemainingSteps() {
        // 回归：delay_wait 等待期间 STOP，等待结束后不得触发后续操作（取消检查在步骤递归入口）
        var rlm = com.zm.kilacraftAI.service.lifecycle.RequestLifecycleManager.getInstance();
        rlm.clearAll();
        UUID pid = UUID.randomUUID();
        long gen = rlm.tryBegin(pid, 1L).getAsLong();
        rlm.cancel(pid, 1L, com.zm.kilacraftAI.skills.framework.lifecycle.CancelCause.STOP);

        org.bukkit.entity.Player player = mock(org.bukkit.entity.Player.class);
        when(player.getUniqueId()).thenReturn(pid);

        com.zm.kilacraftAI.skills.framework.SkillManager sm = mock(com.zm.kilacraftAI.skills.framework.SkillManager.class);
        com.zm.kilacraftAI.skills.framework.Skill skill = mock(com.zm.kilacraftAI.skills.framework.Skill.class);
        doReturn(java.util.concurrent.CompletableFuture.completedFuture(SkillResult.success("ok")))
                .when(skill).execute(any());
        when(sm.getSkill("test_skill")).thenReturn(skill);

        TaskPlan plan = new TaskPlan("t");
        plan.addStep(new TaskStep("step_0", "test_skill", "run", Map.of(), List.of()));
        plan.addStep(new TaskStep("step_1", "test_skill", "run", Map.of(), List.of()));
        SkillContext baseCtx = new SkillContext(player, null, Map.of());

        new TaskExecutor(sm).executeTask(plan, baseCtx, null, "msg", null, null, 0, gen).join();

        // 取消后任何技能都不得执行（短路发生在步骤入口）
        verify(skill, never()).execute(any());
        rlm.clearAll();
    }
}
