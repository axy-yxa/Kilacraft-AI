package com.zm.kilacraftAI.skills.framework;

import com.google.gson.JsonObject;
import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.config.ConfigManager;
import com.zm.kilacraftAI.common.util.LLMResponseUtil;
import com.zm.kilacraftAI.config.IntentPromptConfigManager;
import com.zm.kilacraftAI.skills.framework.task.TaskPlan;
import com.zm.kilacraftAI.skills.framework.task.TaskStep;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Set;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * SkillIntentRecognizer 单元测试（parsePhase1Response / parseIntentFromResponse 全分支 +
 * parseTaskPlanFromResponse / extractJson / valueToString / TaskPlan.createInvalid）。
 *
 * @author Zm_Mmm
 * @since 2026-06-16
 */
class SkillIntentRecognizerTest {

    private SkillIntentRecognizer recognizer;
    private SkillManager skillManager;
    private MockedStatic<KilacraftAI> staticMock;

    @BeforeEach
    void setUp() {
        skillManager = mock(SkillManager.class);
        KilacraftAI plugin = mock(KilacraftAI.class);
        when(plugin.getLogger()).thenReturn(Logger.getGlobal());
        staticMock = mockStatic(KilacraftAI.class);
        staticMock.when(KilacraftAI::getInstance).thenReturn(plugin);
        recognizer = new SkillIntentRecognizer(
            mock(ConfigManager.class), mock(IntentPromptConfigManager.class), skillManager);
    }

    @AfterEach
    void tearDown() { staticMock.close(); }

    @SuppressWarnings("unchecked")
    private Set<String> parseP1(String r) throws Throwable {
        return (Set<String>) invoke("parsePhase1Response", new Class[]{String.class}, r);
    }

    private TaskPlan parseIntent(String r) throws Throwable {
        return (TaskPlan) invoke("parseIntentFromResponse", new Class[]{String.class}, r);
    }

    private TaskPlan parseTaskPlan(JsonObject json) throws Throwable {
        return (TaskPlan) invoke("parseTaskPlanFromResponse", new Class[]{JsonObject.class}, json);
    }

    private String extractJson(String r) throws Throwable {
        return (String) invoke("extractJson", new Class[]{String.class}, r);
    }

    private String valueToString(com.google.gson.JsonElement v) throws Throwable {
        return (String) invoke("valueToString", new Class[]{com.google.gson.JsonElement.class}, v);
    }

    private Object invoke(String name, Class<?>[] paramTypes, Object arg) throws Throwable {
        Method m = SkillIntentRecognizer.class.getDeclaredMethod(name, paramTypes);
        m.setAccessible(true);
        try {
            return m.invoke(recognizer, arg);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    private void skillExists(String... names) {
        for (String n : names) when(skillManager.getSkill(n)).thenReturn(mock(Skill.class));
    }

    // ========== parsePhase1Response ==========

    @Test @DisplayName("有效 skill_names") void validSkills() throws Throwable {
        skillExists("bukkit", "market");
        Set<String> r = parseP1("{\"skill_names\":[\"bukkit\",\"market\"]}");
        assertTrue(r.contains("bukkit"));
        assertTrue(r.contains("market"));
    }
    @Test @DisplayName("未注册技能忽略") void unknownIgnored() throws Throwable {
        skillExists("bukkit");
        Set<String> r = parseP1("{\"skill_names\":[\"bukkit\",\"ghost\"]}");
        assertTrue(r.contains("bukkit")); assertFalse(r.contains("ghost"));
    }
    @Test @DisplayName("skill_names 缺失/null → 空集") void missingName() throws Throwable {
        assertTrue(parseP1("{}").isEmpty());
        assertTrue(parseP1("{\"skill_names\":null}").isEmpty());
    }
    @Test @DisplayName("无效 JSON → 空集") void invalidJson() throws Throwable {
        assertTrue(parseP1("garbage").isEmpty());
    }
    @Test @DisplayName("null → 空集") void nullRsp() throws Throwable { assertTrue(parseP1(null).isEmpty()); }
    @Test @DisplayName("空数组") void emptyArr() throws Throwable { assertTrue(parseP1("{\"skill_names\":[]}").isEmpty()); }
    @Test @DisplayName("缺闭合括号 → 自动修复") void autoRepair() throws Throwable {
        skillExists("bukkit");
        Set<String> r = parseP1("{\"skill_names\":[\"bukkit\"]");
        assertTrue(r.contains("bukkit"));
    }

    // ========== extractJson ==========

    @Test @DisplayName("extractJson：正常 JSON") void extractJsonValid() throws Throwable {
        assertEquals("{\"a\":1}", extractJson("{\"a\":1}"));
    }
    @Test @DisplayName("extractJson：前面有文本") void extractJsonWithLeadingText() throws Throwable {
        assertEquals("{\"a\":1}", extractJson("ok {\"a\":1} done"));
    }
    @Test @DisplayName("extractJson：无花括号 → trim") void extractJsonNoBraces() throws Throwable {
        assertEquals("hello", extractJson("  hello  "));
    }
    @Test @DisplayName("extractJson：null → null") void extractJsonNull() throws Throwable {
        assertNull(extractJson(null));
    }

    // ========== valueToString ==========

    @Test @DisplayName("valueToString：Primitive → 字符串") void valueToStringPrimitive() throws Throwable {
        com.google.gson.JsonPrimitive p = new com.google.gson.JsonPrimitive("ok");
        assertEquals("ok", valueToString(p));
    }
    @Test @DisplayName("valueToString：嵌套 Object → JSON 序列化") void valueToStringObject() throws Throwable {
        JsonObject obj = new JsonObject();
        obj.addProperty("x", 1);
        assertEquals("{\"x\":1}", valueToString(obj));
    }
    @Test @DisplayName("valueToString：Array → JSON 序列化") void valueToStringArray() throws Throwable {
        com.google.gson.JsonArray arr = new com.google.gson.JsonArray();
        arr.add("a"); arr.add("b");
        assertEquals("[\"a\",\"b\"]", valueToString(arr));
    }

    // ========== parseIntentFromResponse ==========

    @Test @DisplayName("单步任务：正常解析 → 1 步 TaskPlan") void parseSingleIntent() throws Throwable {
        skillExists("market");
        TaskPlan p = parseIntent("{\"goal\":\"买钻石\",\"steps\":[" +
            "{\"id\":\"s1\",\"skill_name\":\"market\",\"action\":\"buy\",\"entities\":{\"item\":\"diamond\"}}]}");
        assertTrue(p.isValid());
        assertEquals(1, p.getStepCount());
        TaskStep step = p.getSteps().get(0);
        assertEquals("market", step.getSkillName());
        assertEquals("buy", step.getAction());
        assertEquals("diamond", step.getEntities().get("item"));
    }

    @Test @DisplayName("单步任务：未知 skill_name → 无效意图") void parseIntentUnknownSkill() throws Throwable {
        TaskPlan p = parseIntent("{\"goal\":\"x\",\"steps\":[" +
            "{\"id\":\"s1\",\"skill_name\":\"ghost\",\"action\":\"x\"}]}");
        assertFalse(p.isValid()); // 未知技能=无效
    }

    @Test @DisplayName("单步任务：未知 skill_name → 无效意图 skillFailed=true（技能路径失败信号）")
    void parseIntentUnknownSkillMarksSkillFailure() throws Throwable {
        TaskPlan p = parseIntent("{\"goal\":\"x\",\"steps\":[" +
            "{\"id\":\"s1\",\"skill_name\":\"ghost\",\"action\":\"x\"}]}");
        assertTrue(p.isSkillFailed());
        assertTrue(p.getInvalidReason() != null, "技能路径失败应有无效原因");
    }

    @Test @DisplayName("单步任务：JSON 解析失败 → 无效意图 skillFailed=true")
    void parseIntentJsonFailureMarksSkillFailure() throws Throwable {
        TaskPlan p = parseIntent("{broken json");
        assertTrue(p.isSkillFailed());
        assertTrue(p.getInvalidReason() != null, "解析失败应有无效原因");
    }

    @Test @DisplayName("TaskPlan.createInvalid：skillFailed=false（非技能请求）")
    void createInvalidNonSkill() {
        TaskPlan p = TaskPlan.createInvalid("非技能请求", false, null);
        assertFalse(p.isValid());
        assertFalse(p.isSkillFailed());
        assertEquals("非技能请求", p.getInvalidReason());
    }

    @Test @DisplayName("TaskPlan.createInvalid：skillFailed=true（技能路径失败）")
    void createInvalidSkillFailed() {
        TaskPlan p = TaskPlan.createInvalid("技能名称无效", true, null);
        assertFalse(p.isValid());
        assertTrue(p.isSkillFailed());
        assertEquals("技能名称无效", p.getInvalidReason());
    }

    @Test @DisplayName("parseIntentFromResponse：Provider 错误响应（Phase2 已确认技能请求）→ 无效意图 skillFailed=true")
    void parseIntentProviderErrorMarksSkillFailure() throws Throwable {
        // Phase2 的 LLM 调用返回 §c 错误（Provider 故障），Phase1 已确认这是技能请求 → 属技能路径失败
        TaskPlan p = parseIntent(LLMResponseUtil.errorResponse("模型名有误"));
        assertFalse(p.isValid());
        assertTrue(p.isSkillFailed());
        assertTrue(p.getInvalidReason() != null, "Provider 错误应有无效原因");
    }

    @Test @DisplayName("parseIntentFromResponse：空 steps（闲聊/无匹配）→ 无效意图 skillFailed=false，静默回退")
    void parseIntentEmptyStepsNoPrefix() throws Throwable {
        // goal+steps 但 steps 为空数组 → 非技能请求（skillFailed=false），不应注入 [FAILURE]
        TaskPlan p = parseIntent("{\"goal\":\"闲聊\",\"steps\":[],\"reasoning\":\"用户只是闲聊\"}");
        assertFalse(p.isValid());
        assertFalse(p.isSkillFailed());
    }

    @Test @DisplayName("单步任务：步骤缺失 skill_name → 无效意图") void parseIntentNoSkillName() throws Throwable {
        TaskPlan p = parseIntent("{\"goal\":\"x\",\"steps\":[" +
            "{\"id\":\"s1\",\"action\":\"x\"}]}");
        assertFalse(p.isValid());
    }

    @Test @DisplayName("单步任务：entities 含嵌套 Object → valueToString 序列化") void parseIntentNestedEntities() throws Throwable {
        skillExists("market");
        TaskPlan p = parseIntent("{\"goal\":\"list\",\"steps\":[" +
            "{\"id\":\"s1\",\"skill_name\":\"market\",\"action\":\"list\",\"entities\":{\"meta\":{\"x\":5}}}]}");
        assertTrue(p.isValid());
        assertEquals("{\"x\":5}", p.getSteps().get(0).getEntities().get("meta"));
    }

    @Test @DisplayName("多步骤：正常解析 2 步 + 依赖") void parseMultiStep() throws Throwable {
        skillExists("bukkit", "market");
        TaskPlan p = parseIntent("{\"goal\":\"test\",\"steps\":[" +
            "{\"id\":\"s1\",\"skill_name\":\"bukkit\",\"action\":\"get\"}," +
            "{\"id\":\"s2\",\"skill_name\":\"market\",\"action\":\"buy\",\"depends_on\":[\"s1\"]}" +
            "]}");
        assertTrue(p.isValid());
        assertEquals("test", p.getGoal());
        assertEquals(2, p.getStepCount());
    }

    @Test @DisplayName("多步骤：含无效 skill_name 的步骤被跳过") void parseMultiStepSkipInvalid() throws Throwable {
        skillExists("bukkit");
        TaskPlan p = parseIntent("{\"goal\":\"t\",\"steps\":[" +
            "{\"id\":\"s1\",\"skill_name\":\"bukkit\",\"action\":\"get\"}," +
            "{\"id\":\"s2\",\"skill_name\":\"ghost\",\"action\":\"x\"}" +
            "]}");
        assertEquals(1, p.getStepCount()); // ghost 被跳过
    }

    @Test @DisplayName("多步骤：skill_name 或 action 缺失 → 步骤跳过") void parseMultiStepMissingFields() throws Throwable {
        skillExists("bukkit");
        TaskPlan p = parseIntent("{\"goal\":\"t\",\"steps\":[" +
            "{\"id\":\"s1\",\"skill_name\":\"bukkit\"}," +
            "{\"id\":\"s2\",\"action\":\"x\"}" +
            "]}");
        assertEquals(0, p.getStepCount());
    }

    @Test @DisplayName("单步 TaskPlan：1 步即有效单步任务") void singleStepTaskPlanValid() throws Throwable {
        skillExists("market");
        TaskPlan p = parseIntent("{\"goal\":\"buy\",\"steps\":[{\"skill_name\":\"market\",\"action\":\"buy\"}]}");
        assertTrue(p.isValid());
        assertEquals(1, p.getStepCount());
        assertEquals("market", p.getSteps().get(0).getSkillName());
        assertEquals("buy", p.getSteps().get(0).getAction());
    }

    @Test @DisplayName("单步缺 skill_name → 无效（技能失败）") void singleStepMissingSkillInvalid() throws Throwable {
        TaskPlan p = parseIntent("{\"goal\":\"x\",\"steps\":[{\"action\":\"y\"}]}");
        assertFalse(p.isValid());
    }

    @Test @DisplayName("完整 JSON 单步任务解析") void parseIntentValidJson() throws Throwable {
        skillExists("market");
        TaskPlan p = parseIntent("{\"goal\":\"buy\",\"steps\":[" +
            "{\"id\":\"s1\",\"skill_name\":\"market\",\"action\":\"buy\"}]}");
        assertTrue(p.isValid());
    }

    @Test @DisplayName("无效 JSON（修复后也失败）→ 无效意图") void parseIntentGarbage() throws Throwable {
        TaskPlan p = parseIntent("not-json-at-all");
        assertFalse(p.isValid());
    }

    @Test @DisplayName("extractJson null → 无效意图") void parseIntentFromNullJson() throws Throwable {
        TaskPlan p = parseIntent(null);
        assertFalse(p.isValid());
    }

    // ========== parseTaskPlanFromResponse ==========

    @Test @DisplayName("parseTaskPlan：正常解析（含 depends_on）") void taskPlanWithDependsOn() throws Throwable {
        skillExists("bukkit", "market");
        JsonObject json = new com.google.gson.Gson().fromJson(
            "{\"goal\":\"g\",\"steps\":[" +
            "{\"id\":\"a\",\"skill_name\":\"bukkit\",\"action\":\"get\",\"depends_on\":[]}," +
            "{\"id\":\"b\",\"skill_name\":\"market\",\"action\":\"send\",\"entities\":{\"amt\":\"100\"},\"depends_on\":[\"a\"]}" +
            "]}", JsonObject.class);
        TaskPlan p = parseTaskPlan(json);
        assertEquals("g", p.getGoal());
        assertEquals(2, p.getStepCount());
    }

    @Test @DisplayName("parseTaskPlan：无 id → 自动生成 step_N") void taskPlanAutoId() throws Throwable {
        skillExists("bukkit");
        JsonObject json = new com.google.gson.Gson().fromJson(
            "{\"goal\":\"g\",\"steps\":[{\"skill_name\":\"bukkit\",\"action\":\"get\"}]}", JsonObject.class);
        TaskPlan p = parseTaskPlan(json);
        assertEquals(1, p.getStepCount());
    }

    @Test @DisplayName("parseTaskPlan：goal 缺失 → RuntimeException → null（M6）") void taskPlanNoGoal() throws Throwable {
        JsonObject json = new com.google.gson.Gson().fromJson("{\"steps\":[]}", JsonObject.class);
        assertNull(parseTaskPlan(json));
    }

    @Test @DisplayName("parseTaskPlan：顶层 reasoning 解析（能力缺口声明）") void taskPlanWithReasoning() throws Throwable {
        skillExists("bukkit");
        JsonObject json = new com.google.gson.Gson().fromJson(
            "{\"goal\":\"g\",\"reasoning\":\"可用技能中没有直接传送动作，无法执行传送\"," +
            "\"steps\":[{\"id\":\"a\",\"skill_name\":\"bukkit\",\"action\":\"get\",\"depends_on\":[]}]}", JsonObject.class);
        TaskPlan p = parseTaskPlan(json);
        assertNotNull(p.getReasoning());
        assertTrue(p.getReasoning().contains("无法执行"));
    }

    @Test @DisplayName("单步任务：reasoning 解析（能力缺口声明）") void singleIntentWithReasoning() throws Throwable {
        skillExists("player_info");
        TaskPlan p = parseIntent("{\"goal\":\"g\",\"reasoning\":\"用户请求传送，但可用技能中没有直接传送动作，无法执行传送，仅能查询坐标\"," +
            "\"steps\":[{\"id\":\"s1\",\"skill_name\":\"player_info\",\"action\":\"get_player_last_death\",\"entities\":{},\"depends_on\":[]}]}");
        assertTrue(p.isValid());
        assertNotNull(p.getReasoning());
        assertTrue(p.getReasoning().contains("无法执行"));
    }

    @Test @DisplayName("单步 TaskPlan：reasoning 保留") void singleStepTaskPlanKeepsReasoning() throws Throwable {
        skillExists("player_info");
        TaskPlan p = parseIntent("{\"goal\":\"g\",\"reasoning\":\"无对应能力，无法执行\"," +
            "\"steps\":[{\"id\":\"step_0\",\"skill_name\":\"player_info\",\"action\":\"get_player_last_death\",\"entities\":{},\"depends_on\":[]}]}");
        assertTrue(p.getReasoning().contains("无法执行"));
    }

    // ========== isValidSkillName ==========

    private boolean isValidSkillName(String name) throws Throwable {
        return (boolean) invoke("isValidSkillName", new Class[]{String.class}, name);
    }

    @Test @DisplayName("null → false") void isValidNull() throws Throwable {
        assertFalse(isValidSkillName(null));
    }

    @Test @DisplayName("已注册 Skill → true") void isValidRegistered() throws Throwable {
        when(skillManager.getSkill("bukkit")).thenReturn(mock(Skill.class));
        assertTrue(isValidSkillName("bukkit"));
    }

    @Test @DisplayName("未注册 Skill → false") void isValidUnknown() throws Throwable {
        when(skillManager.getSkill("unknown")).thenReturn(null);
        assertFalse(isValidSkillName("unknown"));
    }

    // ========== buildPhase1SkillDescription ==========

    private String buildPhase1(Player caller) throws Throwable {
        return (String) invoke("buildPhase1SkillDescription", new Class[]{Player.class}, caller);
    }

    private Skill mockSkill(String name, String desc, String perm) {
        Skill s = mock(Skill.class);
        when(s.getName()).thenReturn(name);
        when(s.getDescription()).thenReturn(desc);
        when(s.getRequiredPermission()).thenReturn(perm);
        return s;
    }

    @Test @DisplayName("caller=null（控制台）→ 渲染 getAvailableSkills 返回的全部 Skill")
    void phase1Console() throws Throwable {
        List<Skill> skills = List.of(mockSkill("A", "Skill A", "perm.a"), mockSkill("B", "Skill B", null));
        when(skillManager.getAvailableSkills(null)).thenReturn(skills);
        String r = buildPhase1(null);
        assertTrue(r.contains("A"));
        assertTrue(r.contains("B"));
    }

    @Test @DisplayName("玩家有权限的 Skill 被渲染（权限过滤由 getAvailableSkills 完成）")
    void phase1PlayerWithPerm() throws Throwable {
        Player p = mock(Player.class);
        List<Skill> skills = List.of(mockSkill("A", "Skill A", "perm.a"));
        when(skillManager.getAvailableSkills(p)).thenReturn(skills);
        String r = buildPhase1(p);
        assertTrue(r.contains("A"), "有权限的 A 应在列表中");
        assertFalse(r.contains("B"), "无权限的 B 不应在列表中");
    }

    @Test @DisplayName("getAvailableSkills 返回的 Skill 均渲染（含无权限要求者）")
    void phase1NoPermRequired() throws Throwable {
        Player p = mock(Player.class);
        List<Skill> skills = List.of(mockSkill("A", "Skill A", null));
        when(skillManager.getAvailableSkills(p)).thenReturn(skills);
        String r = buildPhase1(p);
        assertTrue(r.contains("A"), "无权限要求的 Skill 应在列表中");
    }

    // ========== buildPhase2SkillDescription ==========

    private String buildPhase2(Player caller, Set<String> selected) throws Throwable {
        Method m = SkillIntentRecognizer.class.getDeclaredMethod("buildPhase2SkillDescription", Player.class, Set.class);
        m.setAccessible(true);
        try { return (String) m.invoke(recognizer, caller, selected); }
        catch (InvocationTargetException e) { throw e.getCause(); }
    }

    @Test @DisplayName("仅选中且在可用集合的 Skill 出现在 Phase 2")
    void phase2Filtering() throws Throwable {
        List<Skill> skills = List.of(mockSkill("A", "Skill A", null), mockSkill("B", "Skill B", null), mockSkill("C", "Skill C", null));
        when(skillManager.getAvailableSkills(null)).thenReturn(skills);
        String r = buildPhase2(null, Set.of("A", "C"));
        assertTrue(r.contains("A"), "选中的 A 应在 Phase 2");
        assertFalse(r.contains("B"), "未选中的 B 不应在 Phase 2");
        assertTrue(r.contains("C"), "选中的 C 应在 Phase 2");
    }

    @Test @DisplayName("Phase 2 仅渲染可用集合中的选中 Skill（权限过滤由 getAvailableSkills 完成）")
    void phase2PermissionCheck() throws Throwable {
        Player p = mock(Player.class);
        // 可用集合仅 A（B 无权限已被 getAvailableSkills 排除）
        List<Skill> skills = List.of(mockSkill("A", "Skill A", "perm.a"));
        when(skillManager.getAvailableSkills(p)).thenReturn(skills);
        String r = buildPhase2(p, Set.of("A", "B"));
        assertTrue(r.contains("A"), "可用的 A 应在 Phase 2");
        assertFalse(r.contains("B"), "不可用的 B 不应在 Phase 2");
    }
}
