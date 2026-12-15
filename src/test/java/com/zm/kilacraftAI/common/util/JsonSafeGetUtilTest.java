package com.zm.kilacraftAI.common.util;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonSyntaxException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;

import static org.junit.jupiter.api.Assertions.*;

/**
 * repairJsonBraces 健壮性测试
 * 基于真实 LLM 输出 JSON 模拟不同位置的格式错误
 *
 * 核心原则：能修就修，修不了原样返回让外层 catch 处理
 */
class JsonSafeGetUtilTest {

    private static final Gson GSON = new Gson();

    // ========== 真实数据基线 ==========

    private static final String PHASE1 =
            "{\"skill_names\": [\"WebSearch\", \"player_status\", \"cmi\", \"utility\", \"sound_fx\"]}";

    private static final String SINGLE_INTENT =
            "{\"skill_name\": \"player_stats\", \"action\": \"get_player_stats\", " +
                    "\"entities\": {\"stat_name\": \"deaths\", \"target_player\": \"zmjiushizhemoz\"}, \"confidence\": 0.95}";

    // 深度嵌套的多步骤任务 JSON（用于测试大括号修复工具对复杂结构的处理）
    private static final String DEEPLY_NESTED_TASKPLAN =
            "{\"goal\": \"多步骤任务\", \"steps\": [{\"id\": \"step_1\", \"skill_name\": \"cmi\", " +
                    "\"action\": \"teleport_home\", \"entities\": {\"home_name\": \"{step_0.homes[0].home_name}\"}, " +
                    "\"depends_on\": [\"step_0\"]}, " +
                    "{\"id\": \"step_0\", \"skill_name\": \"cmi\", \"action\": \"query_homes\", " +
                    "\"entities\": {}, \"depends_on\": []}]}";

    // ====================================================================
    // 1. 正常输入 - 不应被修改
    // ====================================================================

    @Nested
    @DisplayName("1. 正常输入不被修改")
    class NormalInput {

        @Test
        @DisplayName("完整 JSON 不变")
        void completeJsonUnmodified() {
            assertEquals(PHASE1, JsonSafeGetUtil.repairJsonBraces(PHASE1));
            assertEquals(SINGLE_INTENT, JsonSafeGetUtil.repairJsonBraces(SINGLE_INTENT));
            assertEquals(DEEPLY_NESTED_TASKPLAN, JsonSafeGetUtil.repairJsonBraces(DEEPLY_NESTED_TASKPLAN));
        }

        @Test
        @DisplayName("空对象和空数组")
        void emptyStructures() {
            assertEquals("{}", JsonSafeGetUtil.repairJsonBraces("{}"));
            assertEquals("[]", JsonSafeGetUtil.repairJsonBraces("[]"));
            assertEquals("{\"a\": []}", JsonSafeGetUtil.repairJsonBraces("{\"a\": []}"));
        }

        @Test
        @DisplayName("纯数字/布尔/字符串 JSON 值")
        void variousValueTypes() {
            String json = "{\"num\": 42, \"bool\": true, \"str\": \"hello\", \"nested\": {\"a\": [1, 2]}}";
            assertEquals(json, JsonSafeGetUtil.repairJsonBraces(json));
        }

        @Test
        @DisplayName("null 输入返回 null")
        void nullInput() {
            assertNull(JsonSafeGetUtil.repairJsonBraces(null));
        }

        @Test
        @DisplayName("空字符串原样返回")
        void emptyString() {
            assertEquals("", JsonSafeGetUtil.repairJsonBraces(""));
        }

        @Test
        @DisplayName("纯文本（无 JSON）原样返回")
        void plainText() {
            assertEquals("hello world", JsonSafeGetUtil.repairJsonBraces("hello world"));
        }

        @Test
        @DisplayName("幂等性：多次调用结果一致")
        void idempotent() {
            String repaired = JsonSafeGetUtil.repairJsonBraces(DEEPLY_NESTED_TASKPLAN);
            assertEquals(repaired, JsonSafeGetUtil.repairJsonBraces(repaired));
        }
    }

    // ====================================================================
    // 2. 尾部逗号修复
    // ====================================================================

    @Nested
    @DisplayName("2. 尾部逗号修复")
    class TrailingComma {

        @Test
        @DisplayName("对象末尾逗号: {\"a\":1,}")
        void objectTrailingComma() {
            String broken = "{\"skill_name\": \"cmi\", \"action\": \"teleport\", }";
            String repaired = JsonSafeGetUtil.repairJsonBraces(broken);
            assertJsonParsable(repaired);
            assertEquals("cmi", GSON.fromJson(repaired, JsonObject.class).get("skill_name").getAsString());
        }

        @Test
        @DisplayName("数组末尾逗号: [1,2,]")
        void arrayTrailingComma() {
            String broken = "{\"skill_names\": [\"WebSearch\", \"cmi\", ]}";
            String repaired = JsonSafeGetUtil.repairJsonBraces(broken);
            assertJsonParsable(repaired);
            assertEquals(2, GSON.fromJson(repaired, JsonObject.class).getAsJsonArray("skill_names").size());
        }

        @Test
        @DisplayName("逗号后有空白再接 }: {\"a\":1,   }")
        void trailingCommaWithWhitespace() {
            String broken = "{\"a\": 1, \n }";
            String repaired = JsonSafeGetUtil.repairJsonBraces(broken);
            assertJsonParsable(repaired);
        }

        @Test
        @DisplayName("多层嵌套各层都有尾部逗号")
        void nestedTrailingCommas() {
            String broken = "{\"steps\": [{\"id\": \"s1\", }, ], }";
            String repaired = JsonSafeGetUtil.repairJsonBraces(broken);
            assertJsonParsable(repaired);
        }

        @Test
        @DisplayName("字符串内的逗号不被移除")
        void commaInStringValue() {
            String json = "{\"text\": \"hello, world\", \"a\": 1}";
            assertEquals(json, JsonSafeGetUtil.repairJsonBraces(json));
        }

        @Test
        @DisplayName("字符串内包含 } 前的逗号不被移除")
        void commaBeforeBraceInString() {
            String json = "{\"text\": \"a,}\"}";
            assertEquals(json, JsonSafeGetUtil.repairJsonBraces(json));
        }
    }

    // ====================================================================
    // 3. 缺少闭合 } 修复
    // ====================================================================

    @Nested
    @DisplayName("3. 缺少闭合 } 修复")
    class MissingBrace {

        @Test
        @DisplayName("缺最外层 1 个 }")
        void missingOuterBrace() {
            String broken = "{\"skill_names\": [\"WebSearch\"]";
            String repaired = JsonSafeGetUtil.repairJsonBraces(broken);
            assertJsonParsable(repaired);
        }

        @Test
        @DisplayName("缺 2 个 }：内层 + 外层")
        void missingTwoBraces() {
            String broken = "{\"a\": {\"b\": 1";
            String repaired = JsonSafeGetUtil.repairJsonBraces(broken);
            assertJsonParsable(repaired);
            assertEquals(1, GSON.fromJson(repaired, JsonObject.class)
                    .getAsJsonObject("a").get("b").getAsInt());
        }

        @Test
        @DisplayName("缺 3 个 }：三层嵌套")
        void missingThreeBraces() {
            String broken = "{\"a\": {\"b\": {\"c\": 1";
            String repaired = JsonSafeGetUtil.repairJsonBraces(broken);
            assertJsonParsable(repaired);
        }

        @Test
        @DisplayName("真实场景: entities + 外层共缺 2 个 }")
        void realEntitiesMissing() {
            String broken = "{\"skill_name\": \"player_stats\", \"action\": \"get_player_stats\", " +
                    "\"entities\": {\"stat_name\": \"deaths\", \"target_player\": \"zm\", \"confidence\": 0.95}";
            String repaired = JsonSafeGetUtil.repairJsonBraces(broken);
            assertJsonParsable(repaired);
            assertEquals("player_stats", GSON.fromJson(repaired, JsonObject.class).get("skill_name").getAsString());
        }

        @Test
        @DisplayName("真实场景: 深嵌套 JSON 缺 3 个 }")
        void realNestedMissing() {
            String broken = "{\"goal\": \"test\", \"steps\": [{\"id\": \"s1\", \"skill_name\": \"cmi\", " +
                    "\"action\": \"teleport_home\", \"entities\": {\"home_name\": \"base\", " +
                    "\"opts\": {\"safe\": true}, " +
                    "\"extra\": {\"inner\": {\"goal\": \"g\", \"steps\": []}";
            String repaired = JsonSafeGetUtil.repairJsonBraces(broken);
            assertJsonParsable(repaired);
        }

        @Test
        @DisplayName("最深层截断：内层 steps 末尾缺 ]}}]}}")
        void deepTruncationOnlyBraces() {
            // 所有 ] 都完整，只缺 }
            String broken = "{\"goal\": \"g\", \"steps\": [{\"id\": \"s1\", \"skill_name\": \"cmi\", " +
                    "\"entities\": {\"home_name\": \"base\", " +
                    "\"opts\": {\"safe\": true}, " +
                    "\"extra\": {\"inner\": {\"steps\": []";
            String repaired = JsonSafeGetUtil.repairJsonBraces(broken);
            assertJsonParsable(repaired);
        }
    }

    // ====================================================================
    // 4. 缺少闭合 ] 修复
    // ====================================================================

    @Nested
    @DisplayName("4. 缺少闭合 ] 修复")
    class MissingBracket {

        @Test
        @DisplayName("数组缺 ]：[1, 2")
        void missingArrayBracket() {
            String broken = "{\"steps\": [1, 2";
            String repaired = JsonSafeGetUtil.repairJsonBraces(broken);
            assertJsonParsable(repaired);
        }

        @Test
        @DisplayName("多层嵌套数组各缺 ]")
        void nestedMissingBrackets() {
            String broken = "{\"a\": [{\"b\": [1";
            // 栈: { [ { [ → 需要补 ] } ]
            String repaired = JsonSafeGetUtil.repairJsonBraces(broken);
            assertJsonParsable(repaired);
        }

        @Test
        @DisplayName("空数组 [ 后直接截断")
        void emptyArrayTruncated() {
            String broken = "{\"a\": [";
            String repaired = JsonSafeGetUtil.repairJsonBraces(broken);
            assertJsonParsable(repaired);
        }
    }

    // ====================================================================
    // 5. 混合缺少 } 和 ]（真实截断场景）
    // ====================================================================

    @Nested
    @DisplayName("5. 混合截断（真实 LLM 场景）")
    class MixedTruncation {

        @Test
        @DisplayName("真实日志: 嵌套 JSON column 989 截断")
        void realColumn989Truncation() {
            String broken = "{\"goal\": \"多步骤任务\", \"steps\": [{\"id\": \"step_1\", " +
                    "\"skill_name\": \"cmi\", \"action\": \"teleport_home\", " +
                    "\"entities\": {\"home_name\": \"base\", \"opts\": {" +
                    "\"safe\": true, \"mode\": \"default\"}, " +
                    "\"extra\": {\"inner\": {\"goal\": \"g\", \"steps\": [" +
                    "{\"id\": \"step_0\", \"skill_name\": \"cmi\", \"depends_on\": []}, " +
                    "{\"id\": \"step_1\", \"skill_name\": \"utility\", \"depends_on\": [\"step_0\"]";
            String repaired = JsonSafeGetUtil.repairJsonBraces(broken);
            assertJsonParsable(repaired);
        }

        @Test
        @DisplayName("Phase2: steps 数组中间截断，缺 ]}}")
        void phase2StepsTruncated() {
            String broken = "{\"goal\": \"g\", \"steps\": [{\"id\": \"s1\", \"skill_name\": \"cmi\"}";
            String repaired = JsonSafeGetUtil.repairJsonBraces(broken);
            assertJsonParsable(repaired);
        }

        @Test
        @DisplayName("深嵌套实体值完整截断")
        void nestedEntityFullTruncation() {
            String broken = "{\"goal\": \"g\", \"steps\": [{\"entities\": {" +
                    "\"opts\": {\"inner\": {\"steps\": [" +
                    "{\"id\": \"s0\"}, {\"id\": \"s1\"}";
            String repaired = JsonSafeGetUtil.repairJsonBraces(broken);
            assertJsonParsable(repaired);
        }

        @Test
        @DisplayName("嵌套实体对象截断：只有单个内层键")
        void nestedEntityObjectTruncated() {
            String broken = "{\"goal\": \"g\", \"steps\": [{\"entities\": {" +
                    "\"opts\": {\"safe\": true";
            String repaired = JsonSafeGetUtil.repairJsonBraces(broken);
            assertJsonParsable(repaired);
        }
    }

    // ====================================================================
    // 6. 交叉嵌套 - 无法修复，原样返回
    // ====================================================================

    @Nested
    @DisplayName("6. 交叉嵌套（无法修复，原样返回）")
    class CrossNested {

        @Test
        @DisplayName("} 遇到栈顶 [: {\"a\":[1}")
        void closingBraceMeetsOpenBracket() {
            String broken = "{\"a\": [1}";
            String repaired = JsonSafeGetUtil.repairJsonBraces(broken);
            // 无法修复，原样返回（尾部逗号修复后的结果）
            assertNotNull(repaired);
            // 原样返回意味着 Gson 仍然会报错 — 这是预期行为
            assertThrows(JsonSyntaxException.class, () -> GSON.fromJson(repaired, JsonObject.class));
        }

        @Test
        @DisplayName("] 遇到栈顶 {: {\"a\":1]")
        void closingBracketMeetsOpenBrace() {
            String broken = "{\"a\": 1]";
            String repaired = JsonSafeGetUtil.repairJsonBraces(broken);
            assertNotNull(repaired);
            assertThrows(JsonSyntaxException.class, () -> GSON.fromJson(repaired, JsonObject.class));
        }

        @Test
        @DisplayName("Phase1 真实场景: skill_names 缺 ] 直接接 }")
        void phase1ArrayMissingBracketCrossBrace() {
            String broken = "{\"skill_names\": [\"WebSearch\", \"cmi\"}";
            String repaired = JsonSafeGetUtil.repairJsonBraces(broken);
            assertNotNull(repaired);
            // 交叉嵌套，原样返回
            assertEquals(broken, repaired);
        }

        @Test
        @DisplayName("depends_on:[} 交叉")
        void dependsOnCrossNested() {
            String broken = "{\"goal\": \"test\", \"steps\": [{\"depends_on\": [}]}";
            String repaired = JsonSafeGetUtil.repairJsonBraces(broken);
            assertNotNull(repaired);
            assertEquals(broken, repaired);
        }

        @Test
        @DisplayName("交叉后幂等：多次调用一致")
        void crossNestedIdempotent() {
            String broken = "{\"a\": [1}";
            String repaired = JsonSafeGetUtil.repairJsonBraces(broken);
            assertEquals(repaired, JsonSafeGetUtil.repairJsonBraces(repaired));
        }
    }

    // ====================================================================
    // 7. 多余的闭合符号
    // ====================================================================

    @Nested
    @DisplayName("7. 多余的闭合符号")
    class ExtraClosing {

        @Test
        @DisplayName("多余的 }}} 被过滤")
        void extraBraces() {
            String broken = "{\"a\": 1}}}";
            String repaired = JsonSafeGetUtil.repairJsonBraces(broken);
            // 多余的 2 个 } 被过滤，只剩 {"a": 1}
            assertJsonParsable(repaired);
            assertEquals("{\"a\": 1}", repaired);
        }

        @Test
        @DisplayName("多余的 ]]] 被过滤")
        void extraBrackets() {
            String broken = "[1, 2]]]";
            String repaired = JsonSafeGetUtil.repairJsonBraces(broken);
            // 验证多余的 ] 被移除
            assertEquals("[1, 2]", repaired);
        }

        @Test
        @DisplayName("真实场景: callback 结尾多了一个 }")
        void realCallbackExtraBrace() {
            // 真实日志中的 JSON: 末尾多了 1 个 }
            // 正确闭合: }] steps数组 → } 根对象
            // 错误闭合: }]} → 最后一个 } 多余
            String broken = "{\"goal\":\"g\",\"steps\":[{\"id\":\"s1\",\"entities\":{\"a\":1},\"depends_on\":[]}]}}";
            String repaired = JsonSafeGetUtil.repairJsonBraces(broken);
            assertJsonParsable(repaired);
            assertFalse(repaired.endsWith("}}}"));
        }

        @Test
        @DisplayName("正常 JSON 后追加垃圾 }}} 结果不比原长")
        void validJsonPlusGarbage() {
            String broken = "{\"a\": 1}}}";
            String repaired = JsonSafeGetUtil.repairJsonBraces(broken);
            assertTrue(repaired.length() < broken.length());
        }
    }

    // ====================================================================
    // 8. 字符串内特殊字符不影响解析
    // ====================================================================

    @Nested
    @DisplayName("8. 字符串内特殊字符")
    class StringContent {

        @Test
        @DisplayName("字符串含 { } [ ] 不影响括号统计")
        void bracketsInStringValues() {
            // 真实场景：{step_0.homes[0].home_name}
            String json = "{\"home_name\": \"{step_0.homes[0].home_name}\"}";
            assertEquals(json, JsonSafeGetUtil.repairJsonBraces(json));
        }

        @Test
        @DisplayName("转义引号不影响字符串边界")
        void escapedQuotes() {
            String json = "{\"text\": \"say \\\"hello\\\"\"}";
            assertEquals(json, JsonSafeGetUtil.repairJsonBraces(json));
        }

        @Test
        @DisplayName("转义反斜杠: \\\\")
        void escapedBackslash() {
            String json = "{\"path\": \"C:\\\\Users\\\\test\"}";
            assertEquals(json, JsonSafeGetUtil.repairJsonBraces(json));
        }

        @Test
        @DisplayName("字符串含逗号+}: \"a,}\" 不触发尾部逗号修复")
        void commaBeforeBraceInString() {
            String json = "{\"text\": \"a,}\"}";
            assertEquals(json, JsonSafeGetUtil.repairJsonBraces(json));
            assertJsonParsable(json);
        }

        @Test
        @DisplayName("字符串含 Unicode")
        void unicodeInString() {
            String json = "{\"text\": \"你好世界\"}";
            assertEquals(json, JsonSafeGetUtil.repairJsonBraces(json));
        }

        @Test
        @DisplayName("空字符串值")
        void emptyStringValue() {
            String json = "{\"text\": \"\"}";
            assertEquals(json, JsonSafeGetUtil.repairJsonBraces(json));
        }

        @Test
        @DisplayName("未闭合的字符串（LLM 截断场景）- 修复工具不做处理")
        void unclosedString() {
            // "key": "value 后面截断了
            // 修复工具无法安全修复截断字符串，但不应崩溃
            String broken = "{\"text\": \"hello";
            String repaired = JsonSafeGetUtil.repairJsonBraces(broken);
            assertNotNull(repaired);
            // 不崩溃即可，修复结果可能是错的但那是预期行为
        }

        @Test
        @DisplayName("嵌套 JSON 字符串值（实体值为转义 JSON 字符串）")
        void nestedJsonStringValue() {
            // entities 的某个字段值本身可能是 JSON 字符串
            String json = "{\"opts\": \"{\\\"skill\\\": \\\"G\\\"}\"}";
            assertEquals(json, JsonSafeGetUtil.repairJsonBraces(json));
            assertJsonParsable(json);
        }
    }

    // ====================================================================
    // 9. 组合场景：尾部逗号 + 缺少闭合
    // ====================================================================

    @Nested
    @DisplayName("9. 组合缺陷")
    class CombinedDefects {

        @Test
        @DisplayName("尾部逗号 + 缺 }")
        void trailingCommaAndMissingBrace() {
            String broken = "{\"a\": 1, \"b\": 2,";
            String repaired = JsonSafeGetUtil.repairJsonBraces(broken);
            assertJsonParsable(repaired);
        }

        @Test
        @DisplayName("尾部逗号 + 缺 }}")
        void trailingCommaAndMissingTwoBraces() {
            String broken = "{\"a\": {\"b\": 1,";
            String repaired = JsonSafeGetUtil.repairJsonBraces(broken);
            assertJsonParsable(repaired);
        }

        @Test
        @DisplayName("尾部逗号 + 缺 ]}")
        void trailingCommaAndMissingBracketAndBrace() {
            String broken = "{\"a\": [1, 2,";
            String repaired = JsonSafeGetUtil.repairJsonBraces(broken);
            assertJsonParsable(repaired);
        }

        @Test
        @DisplayName("多处尾部逗号 + 多层缺 }")
        void multipleDefects() {
            String broken = "{\"steps\": [{\"id\": \"s1\", }, {\"id\": \"s2\", ";
            String repaired = JsonSafeGetUtil.repairJsonBraces(broken);
            assertJsonParsable(repaired);
        }
    }

    // ====================================================================
    // 10. 边界/极端情况
    // ====================================================================

    @Nested
    @DisplayName("10. 边界与极端情况")
    class EdgeCases {

        @Test
        @DisplayName("单个 {")
        void singleOpenBrace() {
            String repaired = JsonSafeGetUtil.repairJsonBraces("{");
            assertEquals("{}", repaired);
        }

        @Test
        @DisplayName("单个 [")
        void singleOpenBracket() {
            String repaired = JsonSafeGetUtil.repairJsonBraces("[");
            assertEquals("[]", repaired);
        }

        @Test
        @DisplayName("只有空白字符")
        void whitespaceOnly() {
            assertEquals("   ", JsonSafeGetUtil.repairJsonBraces("   "));
        }

        @Test
        @DisplayName("嵌套 10 层缺闭合")
        void deepNesting() {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 10; i++) {
                sb.append("{\"a\": ");
            }
            sb.append("1");
            // 缺 10 个 }
            String broken = sb.toString();
            String repaired = JsonSafeGetUtil.repairJsonBraces(broken);
            assertJsonParsable(repaired);
        }

        @Test
        @DisplayName("10 层混合 { 和 [ 缺闭合")
        void deepMixedNesting() {
            // { "a": [ { "b": [ { "c": 1
            // 需补 ] } ] } ]
            String broken = "{\"a\": [{\"b\": [{\"c\": 1";
            String repaired = JsonSafeGetUtil.repairJsonBraces(broken);
            assertJsonParsable(repaired);
        }

        @Test
        @DisplayName("大量空白字符在逗号和 } 之间")
        void lotsOfWhitespace() {
            String broken = "{\"a\": 1,  \t\n\r }";
            String repaired = JsonSafeGetUtil.repairJsonBraces(broken);
            assertJsonParsable(repaired);
        }

        @Test
        @DisplayName("JSON 前后有多余文本")
        void jsonWithSurroundingText() {
            // 真实场景：LLM 可能在 JSON 前后输出说明文字
            String broken = "Here is the result: {\"a\": 1}";
            String repaired = JsonSafeGetUtil.repairJsonBraces(broken);
            // 尾部逗号修复不关心文本，只修复逗号/括号
            assertEquals(broken, repaired);
        }
    }

    // ========== 辅助方法 ==========

    /** 断言 JSON 可被 Gson 正确解析为 JsonObject */
    private void assertJsonParsable(String json) {
        JsonObject parsed = GSON.fromJson(json, JsonObject.class);
        assertNotNull(parsed, "JSON 应该能被正确解析: " + json);
    }
}
