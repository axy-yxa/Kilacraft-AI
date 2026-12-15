package com.zm.kilacraftAI.skills.framework;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link SkillContext} 框架确认位（isConfirmed / withConfirmed）单元测试。
 */
class SkillContextConfirmedTest {

    @Test
    @DisplayName("新建 context 默认 isConfirmed=false")
    void isConfirmed_defaultsFalse() {
        SkillContext c = new SkillContext(null, "act", new HashMap<>());
        assertFalse(c.isConfirmed());
    }

    @Test
    @DisplayName("withConfirmed(true/false) 正确置位并返回 this（链式）")
    void withConfirmed_setsFlag() {
        SkillContext c = new SkillContext(null, "act", new HashMap<>());
        assertSame(c, c.withConfirmed(true));
        assertTrue(c.isConfirmed());
        c.withConfirmed(false);
        assertFalse(c.isConfirmed());
    }

    @Test
    @DisplayName("withConfirmed 与 withAudit 链式共存")
    void withConfirmed_survivesWithAuditChain() {
        SkillContext c = new SkillContext(null, "act", new HashMap<>())
                .withConfirmed(true)
                .withAudit("msg", "src");
        assertTrue(c.isConfirmed());
        assertEquals("msg", c.getTriggerMessage());
        assertEquals("src", c.getExecutionSource());
    }

    @Test
    @DisplayName("getEntity：存在返回值，不存在返回 null")
    void getEntity_presentAndAbsent() {
        SkillContext c = new SkillContext(null, "act", new HashMap<>(Map.of("k", "v")));
        assertEquals("v", c.getEntity("k"));
        assertNull(c.getEntity("missing"));
    }

    @Test
    @DisplayName("构造器传入 null entities → 内部回退为空 map（不抛 NPE）")
    void constructor_nullEntities_emptyMap() {
        SkillContext c = new SkillContext(null, "act", null);
        assertNotNull(c.getEntities());
        assertTrue(c.getEntities().isEmpty());
        assertNull(c.getEntity("any"));
    }
}
