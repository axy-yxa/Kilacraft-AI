package com.zm.kilacraftAI.config;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link IntentPromptConfigManager} 待确认续体分类提示词拆分后的契约测试：
 * {@link #getPendingClassifyPrompt()} 返回纯静态契约，
 * {@link #buildPendingOpContext(String, String, String)} 返回每请求变化的操作描述块。
 *
 * <p>用反射注入 {@code pendingClassifyPrompt} 字段绕过 plugin/文件系统依赖，专注验证两方法的输出语义。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-06
 */
class IntentPromptConfigManagerPendingPromptTest {

    private IntentPromptConfigManager manager;

    @BeforeEach
    void setUp() throws Exception {
        manager = new IntentPromptConfigManager(null);
        setField(manager, "pendingClassifyPrompt", "契约文本（mock）");
    }

    @Test
    @DisplayName("getPendingClassifyPrompt：返回配置值，不含操作描述，纯静态")
    void getPendingClassifyPrompt_returnsStaticContract() {
        String prompt = manager.getPendingClassifyPrompt();
        assertEquals("契约文本（mock）", prompt);
        // 关键：静态契约不得包含任何每请求变化的操作描述标记
        assertFalse(prompt.contains("待处理的操作"));
        assertFalse(prompt.contains("【系统"));
    }

    @Test
    @DisplayName("getPendingClassifyPrompt：配置为空时回退内置默认")
    void getPendingClassifyPrompt_fallsBackToDefaultWhenEmpty() throws Exception {
        setField(manager, "pendingClassifyPrompt", "");
        String prompt = manager.getPendingClassifyPrompt();
        assertNotNull(prompt);
        assertTrue(prompt.contains("pending_action"));
    }

    @Test
    @DisplayName("getPendingClassifyPrompt：配置为 null 时回退内置默认")
    void getPendingClassifyPrompt_fallsBackToDefaultWhenNull() throws Exception {
        setField(manager, "pendingClassifyPrompt", null);
        String prompt = manager.getPendingClassifyPrompt();
        assertNotNull(prompt);
        assertTrue(prompt.contains("pending_action"));
    }

    @Test
    @DisplayName("buildPendingOpContext：拼接 skillName.action: message 结构")
    void buildPendingOpContext_formatsOperationDescription() {
        String ctx = manager.buildPendingOpContext("market_action", "transfer_money",
                "即将向 NovaPlayer 转账 $588.88，确认转账吗？");
        assertTrue(ctx.contains("【系统：当前有一笔待处理的操作】"));
        assertTrue(ctx.contains("market_action.transfer_money"));
        assertTrue(ctx.contains("即将向 NovaPlayer 转账 $588.88，确认转账吗？"));
    }

    @Test
    @DisplayName("buildPendingOpContext：message 为 null 时空串兜底，不抛 NPE")
    void buildPendingOpContext_nullMessageSafe() {
        String ctx = manager.buildPendingOpContext("skill", "action", null);
        assertTrue(ctx.contains("skill.action:"));
        // null 不抛异常，冒号后为空
        assertTrue(ctx.trim().endsWith("skill.action:"));
    }

    @Test
    @DisplayName("拆分契约：同一操作描述两次调用，system 段稳定（仅 user 段变化）")
    void splitContract_systemStableAcrossRequests() {
        // 续体1与续体2 操作不同 → system 契约相同（前缀缓存稳定），仅操作描述块不同
        String system1 = manager.getPendingClassifyPrompt();
        String opCtx1 = manager.buildPendingOpContext("market_action", "transfer_money", "转账 $100？");

        String system2 = manager.getPendingClassifyPrompt();
        String opCtx2 = manager.buildPendingOpContext("home_skill", "set_home", "设置家名为 base？");

        assertEquals(system1, system2, "静态契约在多次请求间必须字节一致");
        assertNotEquals(opCtx1, opCtx2, "操作描述块应随请求变化");
    }

    private static void setField(Object target, String fieldName, Object value) throws Exception {
        Field field = IntentPromptConfigManager.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        field.set(target, value);
    }
}
