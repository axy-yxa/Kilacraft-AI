package com.zm.kilacraftAI.skills.framework;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * {@link SkillManager#getAvailableSkills} 权限预检测试。
 *
 * <p>本方法是 /kila skills 列举、/kila run 校验、意图识别提示词过滤三处的唯一真源，
 * 必须保证：控制台见全部、玩家按权限过滤、未声明权限的技能始终可见。</p>
 */
class SkillManagerAvailableSkillsTest {

    private Skill skill(String name, String perm) {
        Skill s = mock(Skill.class);
        when(s.getName()).thenReturn(name);
        when(s.getRequiredPermission()).thenReturn(perm);
        return s;
    }

    @Test
    @DisplayName("caller=null（控制台）→ 返回全部已注册技能")
    void consoleSeesAll() {
        SkillManager sm = new SkillManager();
        sm.registerSkill(skill("a", "perm.a"));
        sm.registerSkill(skill("b", "perm.b"));
        List<Skill> avail = sm.getAvailableSkills(null);
        assertEquals(2, avail.size());
    }

    @Test
    @DisplayName("玩家仅持有部分权限 → 仅返回有权限的技能")
    void playerPartialPerms() {
        SkillManager sm = new SkillManager();
        sm.registerSkill(skill("a", "perm.a"));
        sm.registerSkill(skill("b", "perm.b"));

        Player caller = mock(Player.class);
        when(caller.hasPermission("perm.a")).thenReturn(true);
        when(caller.hasPermission("perm.b")).thenReturn(false);

        List<Skill> avail = sm.getAvailableSkills(caller);
        assertEquals(1, avail.size());
        assertEquals("a", avail.get(0).getName());
    }

    @Test
    @DisplayName("玩家无任何相关权限 → 空列表")
    void playerNoPerms() {
        SkillManager sm = new SkillManager();
        sm.registerSkill(skill("a", "perm.a"));
        Player caller = mock(Player.class);
        assertTrue(sm.getAvailableSkills(caller).isEmpty());
    }

    @Test
    @DisplayName("技能未声明权限节点（getRequiredPermission=null）→ 始终可见")
    void nullPermAlwaysIncluded() {
        SkillManager sm = new SkillManager();
        sm.registerSkill(skill("legacy", null));
        Player caller = mock(Player.class);
        List<Skill> avail = sm.getAvailableSkills(caller);
        assertEquals(1, avail.size());
        assertEquals("legacy", avail.get(0).getName());
    }
}
