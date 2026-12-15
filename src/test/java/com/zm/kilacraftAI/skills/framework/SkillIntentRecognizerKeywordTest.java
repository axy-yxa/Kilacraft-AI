package com.zm.kilacraftAI.skills.framework;

import com.zm.kilacraftAI.skills.framework.resume.PendingAction;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link SkillIntentRecognizer#classifyByKeyword(String, boolean)} 关键词短路测试（中/英词集、归一化、保守不误判）。
 */
class SkillIntentRecognizerKeywordTest {

    // ==================== 中文 ====================

    @Test
    @DisplayName("zh: 确认类词 → CONFIRM")
    void zh_affirm() {
        assertEquals(PendingAction.Type.CONFIRM, SkillIntentRecognizer.classifyByKeyword("确认", true).getType());
        assertEquals(PendingAction.Type.CONFIRM, SkillIntentRecognizer.classifyByKeyword("确定", true).getType());
        assertEquals(PendingAction.Type.CONFIRM, SkillIntentRecognizer.classifyByKeyword("是", true).getType());
        assertEquals(PendingAction.Type.CONFIRM, SkillIntentRecognizer.classifyByKeyword("好", true).getType());
    }

    @Test
    @DisplayName("zh: 归一化——剥离前导填充 + 结尾标点/语气词后命中")
    void zh_normalizeHits() {
        // emmm确认吧 → 确认
        assertEquals(PendingAction.Type.CONFIRM, SkillIntentRecognizer.classifyByKeyword("emmm确认吧", true).getType());
        // 好的 → 好的（已收录带尾形式，第一遍直接命中）
        assertEquals(PendingAction.Type.CONFIRM, SkillIntentRecognizer.classifyByKeyword("好的", true).getType());
        // 确认！ → 确认（结尾标点剥离）
        assertEquals(PendingAction.Type.CONFIRM, SkillIntentRecognizer.classifyByKeyword("确认！", true).getType());
        // 确认了 → 确认（第二遍剥离结尾语气词"了"）
        assertEquals(PendingAction.Type.CONFIRM, SkillIntentRecognizer.classifyByKeyword("确认了", true).getType());
    }

    @Test
    @DisplayName("zh: 取消类词 → CANCEL")
    void zh_cancel() {
        assertEquals(PendingAction.Type.CANCEL, SkillIntentRecognizer.classifyByKeyword("取消", true).getType());
        assertEquals(PendingAction.Type.CANCEL, SkillIntentRecognizer.classifyByKeyword("算了", true).getType());
        assertEquals(PendingAction.Type.CANCEL, SkillIntentRecognizer.classifyByKeyword("不要了", true).getType());
    }

    @Test
    @DisplayName("zh: 补值/无关/否定句 → null（走 LLM）")
    void zh_nonKeyword_null() {
        assertNull(SkillIntentRecognizer.classifyByKeyword("转300", true));
        assertNull(SkillIntentRecognizer.classifyByKeyword("我在哪", true));
        assertNull(SkillIntentRecognizer.classifyByKeyword("不确认", true));     // 否定，不误判
        assertNull(SkillIntentRecognizer.classifyByKeyword("确认吗", true));     // 疑问，不命中
        assertNull(SkillIntentRecognizer.classifyByKeyword("", true));
        assertNull(SkillIntentRecognizer.classifyByKeyword(null, true));
    }

    // ==================== 英文 ====================

    @Test
    @DisplayName("en: yes/ok/confirm → CONFIRM")
    void en_affirm() {
        assertEquals(PendingAction.Type.CONFIRM, SkillIntentRecognizer.classifyByKeyword("yes", false).getType());
        assertEquals(PendingAction.Type.CONFIRM, SkillIntentRecognizer.classifyByKeyword("Ok!", false).getType());
        assertEquals(PendingAction.Type.CONFIRM, SkillIntentRecognizer.classifyByKeyword("confirm", false).getType());
        assertEquals(PendingAction.Type.CONFIRM, SkillIntentRecognizer.classifyByKeyword("sure", false).getType());
    }

    @Test
    @DisplayName("en: cancel/no → CANCEL")
    void en_cancel() {
        assertEquals(PendingAction.Type.CANCEL, SkillIntentRecognizer.classifyByKeyword("cancel", false).getType());
        assertEquals(PendingAction.Type.CANCEL, SkillIntentRecognizer.classifyByKeyword("never mind", false).getType());
        assertEquals(PendingAction.Type.CANCEL, SkillIntentRecognizer.classifyByKeyword("Nope", false).getType());
    }

    @Test
    @DisplayName("en: 补值/无关 → null")
    void en_nonKeyword_null() {
        assertNull(SkillIntentRecognizer.classifyByKeyword("transfer 300", false));
        assertNull(SkillIntentRecognizer.classifyByKeyword("where am I", false));
        assertNull(SkillIntentRecognizer.classifyByKeyword("确认", false));   // 中文词在 en 模式不命中
    }
}
