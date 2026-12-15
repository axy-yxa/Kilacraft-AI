package com.zm.kilacraftAI.skills.framework;

import com.zm.kilacraftAI.skills.framework.resume.PendingAction;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link SkillIntentRecognizer#parsePendingAction(String)} JSON 解析分支测试。
 */
class SkillIntentRecognizerParseTest {

    private final SkillIntentRecognizer recognizer = new SkillIntentRecognizer(null, null, null);

    @Test
    @DisplayName("confirm → CONFIRM")
    void confirm() {
        PendingAction a = recognizer.parsePendingAction("{\"pending_action\":\"confirm\"}");
        assertNotNull(a);
        assertEquals(PendingAction.Type.CONFIRM, a.getType());
    }

    @Test
    @DisplayName("cancel → CANCEL")
    void cancel() {
        PendingAction a = recognizer.parsePendingAction("{\"pending_action\":\"cancel\"}");
        assertEquals(PendingAction.Type.CANCEL, a.getType());
    }

    @Test
    @DisplayName("respond + entities → RESPOND 且携带 entities")
    void respond_withEntities() {
        PendingAction a = recognizer.parsePendingAction("{\"pending_action\":\"respond\",\"entities\":{\"amount\":\"300\"}}");
        assertEquals(PendingAction.Type.RESPOND, a.getType());
        assertEquals("300", a.getEntities().get("amount"));
    }

    @Test
    @DisplayName("none → null（落回正常识别）")
    void none_returnsNull() {
        assertNull(recognizer.parsePendingAction("{\"pending_action\":\"none\"}"));
    }

    @Test
    @DisplayName("未知 pending_action 值 → null")
    void unknown_returnsNull() {
        assertNull(recognizer.parsePendingAction("{\"pending_action\":\"whatever\"}"));
    }

    @Test
    @DisplayName("缺少 pending_action 字段 → null")
    void missingField_returnsNull() {
        assertNull(recognizer.parsePendingAction("{\"foo\":\"bar\"}"));
    }

    @Test
    @DisplayName("pending_action 为 null → null")
    void nullActionField_returnsNull() {
        assertNull(recognizer.parsePendingAction("{\"pending_action\":null}"));
    }

    @Test
    @DisplayName("pending_action 为非字符串（数字）→ null（不抛异常）")
    void nonStringAction_returnsNull() {
        assertNull(recognizer.parsePendingAction("{\"pending_action\":123}"));
    }

    @Test
    @DisplayName("null 输入 → null")
    void nullInput_returnsNull() {
        assertNull(recognizer.parsePendingAction(null));
    }

    @Test
    @DisplayName("非 JSON 文本 → null")
    void nonJson_returnsNull() {
        assertNull(recognizer.parsePendingAction("not json at all"));
    }

    @Test
    @DisplayName("JSON 被散文包裹 → extractJson 仍能提取")
    void wrappedInText_extractsJson() {
        PendingAction a = recognizer.parsePendingAction("Sure: {\"pending_action\":\"confirm\"} done");
        assertNotNull(a);
        assertEquals(PendingAction.Type.CONFIRM, a.getType());
    }

    @Test
    @DisplayName("缺少闭合括号 → repairJsonBraces 修复后解析为 CONFIRM")
    void missingCloseBrace_repairedToConfirm() {
        PendingAction a = recognizer.parsePendingAction("{\"pending_action\":\"confirm\"");
        assertNotNull(a);
        assertEquals(PendingAction.Type.CONFIRM, a.getType());
    }

    @Test
    @DisplayName("entities 嵌套对象 → 序列化为 JSON 字符串（不丢失）")
    void entitiesNestedObject_serialized() {
        PendingAction a = recognizer.parsePendingAction("{\"pending_action\":\"respond\",\"entities\":{\"x\":{}}}");
        assertEquals(PendingAction.Type.RESPOND, a.getType());
        assertNotNull(a.getEntities().get("x"));
    }

    @Test
    @DisplayName("entities 中 null 值被跳过")
    void entitiesNullValue_skipped() {
        PendingAction a = recognizer.parsePendingAction("{\"pending_action\":\"respond\",\"entities\":{\"x\":null}}");
        assertEquals(PendingAction.Type.RESPOND, a.getType());
        assertFalse(a.getEntities().containsKey("x"));
    }
}
