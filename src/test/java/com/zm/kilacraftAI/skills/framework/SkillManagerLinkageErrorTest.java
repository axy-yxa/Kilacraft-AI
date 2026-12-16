package com.zm.kilacraftAI.skills.framework;

import com.zm.kilacraftAI.KilacraftAI;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.HashMap;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * SkillManager 对 LinkageError 的隔离。
 *
 * <p>服务器上的第三方插件与编译目标版本不一致时，技能会在同步路径上抛出
 * {@code NoSuchMethodError} 之类，必须按技能失败处理，不能穿出执行链。</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-16
 */
class SkillManagerLinkageErrorTest {

    private MockedStatic<KilacraftAI> pluginStatic;
    private SkillManager skillManager;
    private Skill skill;
    private SkillIntent intent;
    private SkillContext context;

    @BeforeEach
    void setUp() {
        KilacraftAI plugin = mock(KilacraftAI.class);
        when(plugin.getLogger()).thenReturn(Logger.getLogger("test"));
        pluginStatic = mockStatic(KilacraftAI.class);
        pluginStatic.when(KilacraftAI::getInstance).thenReturn(plugin);

        skill = mock(Skill.class);
        when(skill.getName()).thenReturn("broken");
        skillManager = new SkillManager();
        skillManager.registerSkill(skill);
        intent = new SkillIntent("broken", "act", new HashMap<>(), 0.9, "raw");
        context = new SkillContext(null, "act", new HashMap<>());
    }

    @AfterEach
    void tearDown() {
        pluginStatic.close();
    }

    @Test
    @DisplayName("isAvailable 抛出 LinkageError 时返回失败结果，不穿出执行链")
    void linkageErrorFromIsAvailableIsIsolated() {
        when(skill.isAvailable(any())).thenThrow(new NoSuchMethodError("simulated"));
        SkillResult result = skillManager.executeSkillByIntent(intent, context).join();
        assertFalse(result.isSuccess());
        assertEquals(SkillStatus.FAILURE, result.getStatus());
    }

    @Test
    @DisplayName("execute 同步抛出 LinkageError 时返回失败结果，不穿出执行链")
    void linkageErrorFromExecuteIsIsolated() {
        when(skill.isAvailable(any())).thenReturn(true);
        when(skill.execute(any())).thenThrow(new NoSuchMethodError("simulated"));
        SkillResult result = skillManager.executeSkillByIntent(intent, context).join();
        assertFalse(result.isSuccess());
        assertEquals(SkillStatus.FAILURE, result.getStatus());
    }
}
