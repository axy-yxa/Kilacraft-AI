package com.zm.kilacraftAI.service.mod;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.config.ConfigManager;
import com.zm.kilacraftAI.config.WebConfigManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * ModConnectionManager 单元测试——握手状态/能力位计算/退服清理。
 *
 * @author Zm_Mmm
 * @since 2026-08-10
 */
class ModConnectionManagerTest {

    private KilacraftAI plugin;
    private ConfigManager configManager;
    private ModConnectionManager manager;
    private MockedStatic<KilacraftAI> staticMock;
    private final UUID playerId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        staticMock = Mockito.mockStatic(KilacraftAI.class);
        plugin = mock(KilacraftAI.class);
        when(KilacraftAI.getInstance()).thenReturn(plugin);
        configManager = mock(ConfigManager.class);
        when(plugin.getConfigManager()).thenReturn(configManager);
        when(plugin.getLogger()).thenReturn(java.util.logging.Logger.getGlobal());
        manager = new ModConnectionManager(plugin);
    }

    @AfterEach
    void tearDown() {
        staticMock.close();
    }

    @Test
    @DisplayName("默认未就绪（未握手视为未装 Mod）")
    void defaultNotReady() {
        assertFalse(manager.isModReady(playerId));
    }

    @Test
    @DisplayName("markReady 后就绪，markOffline 后恢复未就绪")
    void readyLifecycle() {
        manager.markReady(playerId, "0.1.0", 1);
        assertTrue(manager.isModReady(playerId));
        manager.markOffline(playerId);
        assertFalse(manager.isModReady(playerId));
    }

    @Test
    @DisplayName("getReadyPlayerIds 只含已就绪玩家")
    void readyIds() {
        UUID other = UUID.randomUUID();
        manager.markReady(playerId, "0.1.0", 1);
        manager.markReady(other, "0.1.0", 1);
        manager.markOffline(other);
        assertEquals(1, manager.getReadyPlayerIds().size());
        assertTrue(manager.getReadyPlayerIds().contains(playerId));
    }

    @Test
    @DisplayName("能力位：webSearch = 配置开启 AND 至少一个供应商配置")
    void capabilitiesWebSearch() {
        WebConfigManager web = mock(WebConfigManager.class);
        when(plugin.getWebConfigManager()).thenReturn(web);

        when(web.isSearchEnabled()).thenReturn(true);
        when(web.hasAnyProviderConfigured()).thenReturn(true);
        assertTrue(manager.capabilities().webSearch());

        when(web.hasAnyProviderConfigured()).thenReturn(false);
        assertFalse(manager.capabilities().webSearch(), "无供应商配置时 webSearch 应为 false");

        when(web.isSearchEnabled()).thenReturn(false);
        when(web.hasAnyProviderConfigured()).thenReturn(true);
        assertFalse(manager.capabilities().webSearch(), "开关关闭时 webSearch 应为 false");
    }

    @Test
    @DisplayName("能力位：deepThinking = llm.deep_thinking_enabled（服主总开关）")
    void capabilitiesDeepThinking() {
        when(configManager.isDeepThinkingEnabled()).thenReturn(true);
        assertTrue(manager.capabilities().deepThinking());
        when(configManager.isDeepThinkingEnabled()).thenReturn(false);
        assertFalse(manager.capabilities().deepThinking());
    }

    @Test
    @DisplayName("能力位：shareEnabled = settings.share_enabled（刷书防护）")
    void capabilitiesShare() {
        when(configManager.isShareEnabled()).thenReturn(true);
        assertTrue(manager.capabilities().shareEnabled());
        when(configManager.isShareEnabled()).thenReturn(false);
        assertFalse(manager.capabilities().shareEnabled());
    }

    @Test
    @DisplayName("cleanup 清空全部就绪状态")
    void cleanupAll() {
        manager.markReady(playerId, "0.1.0", 1);
        manager.cleanup();
        assertFalse(manager.isModReady(playerId));
        assertTrue(manager.getReadyPlayerIds().isEmpty());
    }

    @Test
    @DisplayName("能力位：对话模型自带原生联网搜索且端点已确认支持时，webSearch 也为 true（没配搜索供应商 Key）")
    void capabilitiesWebSearchWithNativeSearch() {
        when(plugin.getWebConfigManager()).thenReturn(null);
        com.zm.kilacraftAI.llm.LLMManager llmManager = mock(com.zm.kilacraftAI.llm.LLMManager.class);
        com.zm.kilacraftAI.llm.GenericLLMProvider provider = mock(com.zm.kilacraftAI.llm.GenericLLMProvider.class);
        when(plugin.getLlmManager()).thenReturn(llmManager);
        when(llmManager.getCurrentProvider()).thenReturn(provider);

        when(provider.nativeSearchStatus()).thenReturn(new com.zm.kilacraftAI.llm.GenericLLMProvider.NativeSearchStatus(
                com.zm.kilacraftAI.llm.DeepSeekServerTools.State.PROBING, "deepseek-flash"));
        assertFalse(manager.capabilities().webSearch(), "探测还没出结论时先不开放");

        when(provider.nativeSearchStatus()).thenReturn(new com.zm.kilacraftAI.llm.GenericLLMProvider.NativeSearchStatus(
                com.zm.kilacraftAI.llm.DeepSeekServerTools.State.SUPPORTED, "deepseek-flash"));
        assertTrue(manager.capabilities().webSearch());
    }
}
