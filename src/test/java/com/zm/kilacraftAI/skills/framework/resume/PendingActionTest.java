package com.zm.kilacraftAI.skills.framework.resume;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link PendingAction} 分类结果单元测试。
 */
class PendingActionTest {

    @Test
    @DisplayName("confirm(): 类型 CONFIRM，entities 为 null")
    void confirm() {
        PendingAction a = PendingAction.confirm();
        assertEquals(PendingAction.Type.CONFIRM, a.getType());
        assertNull(a.getEntities());
    }

    @Test
    @DisplayName("cancel(): 类型 CANCEL，entities 为 null")
    void cancel() {
        PendingAction a = PendingAction.cancel();
        assertEquals(PendingAction.Type.CANCEL, a.getType());
        assertNull(a.getEntities());
    }

    @Test
    @DisplayName("respond(map): 类型 RESPOND，携带 entities")
    void respond_withEntities() {
        PendingAction a = PendingAction.respond(Map.of("amount", "300"));
        assertEquals(PendingAction.Type.RESPOND, a.getType());
        assertEquals("300", a.getEntities().get("amount"));
    }

    @Test
    @DisplayName("respond(null): 类型 RESPOND，entities 为 null（不抛异常）")
    void respond_nullEntities() {
        PendingAction a = PendingAction.respond(null);
        assertEquals(PendingAction.Type.RESPOND, a.getType());
        assertNull(a.getEntities());
    }
}
