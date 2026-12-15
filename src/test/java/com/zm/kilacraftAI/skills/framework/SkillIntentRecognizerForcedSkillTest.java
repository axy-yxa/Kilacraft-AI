package com.zm.kilacraftAI.skills.framework;

import com.zm.kilacraftAI.config.ConfigManager;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * {@link SkillIntentRecognizer#recognizeForcedSkill} 守卫路径测试（不触达 LLM）。
 *
 * <p>/kila run 的可靠兜底依赖这些守卫：configManager 未就绪、技能名为空、技能不在调用者可用集合
 * 时必须返回 null 而非发起 LLM 请求。LLM 正常路径属集成范畴。</p>
 */
class SkillIntentRecognizerForcedSkillTest {

    @Test
    @DisplayName("configManager=null → 直接返回 null")
    void configManagerNull() {
        SkillIntentRecognizer rec = new SkillIntentRecognizer(null, null, new SkillManager());
        assertNull(rec.recognizeForcedSkill("msg", new ArrayDeque<>(), mock(Player.class), "x", 0L).join());
    }

    @Test
    @DisplayName("forcedSkillName=null → 返回 null")
    void forcedNameNull() {
        SkillIntentRecognizer rec = new SkillIntentRecognizer(mock(ConfigManager.class), null, new SkillManager());
        assertNull(rec.recognizeForcedSkill("msg", new ArrayDeque<>(), mock(Player.class), null, 0L).join());
    }

    @Test
    @DisplayName("技能不在调用者可用集合（无权限/未注册）→ 返回 null，不调 LLM")
    void skillNotPermitted() {
        SkillManager sm = new SkillManager();
        Skill skill = mock(Skill.class);
        when(skill.getName()).thenReturn("guarded");
        when(skill.getRequiredPermission()).thenReturn("perm.guarded");
        sm.registerSkill(skill);

        SkillIntentRecognizer rec = new SkillIntentRecognizer(mock(ConfigManager.class), null, sm);
        Player caller = mock(Player.class);
        // caller 无 perm.guarded → getAvailableSkills 返回空 → permitted=false → null（不触达 LLM/plugin）
        assertNull(rec.recognizeForcedSkill("msg", new ArrayDeque<>(), caller, "guarded", 0L).join());
    }
}
