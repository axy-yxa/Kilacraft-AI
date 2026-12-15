package com.zm.kilacraftAI.service.mod;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.config.ConfigManager;
import com.zm.kilacraftAI.service.conversation.ConversationManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * ModConfigRegistry 单元测试——白名单配置项校验（类型/范围/写回）。
 *
 * <p>Mock KilacraftAI + 临时数据目录（web.yml/behavior.yml 写回用真实文件验证）。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-10
 */
class ModConfigRegistryTest {

    private KilacraftAI plugin;
    private ConfigManager configManager;
    private ModConfigRegistry registry;
    private Path tempDataFolder;
    private MockedStatic<KilacraftAI> staticMock;

    @BeforeEach
    void setUp() throws Exception {
        staticMock = Mockito.mockStatic(KilacraftAI.class);
        plugin = mock(KilacraftAI.class);
        when(KilacraftAI.getInstance()).thenReturn(plugin);
        configManager = mock(ConfigManager.class);
        when(plugin.getConfigManager()).thenReturn(configManager);
        when(plugin.getDataFolder()).thenReturn(Files.createTempDirectory("kila-config-test").toFile());
        when(plugin.getConversationManager()).thenReturn(mock(ConversationManager.class));
        when(plugin.getLogger()).thenReturn(java.util.logging.Logger.getGlobal());
        when(plugin.getConfig()).thenReturn(org.mockito.Mockito.mock(org.bukkit.configuration.file.FileConfiguration.class));
        when(plugin.getModChannelHandler()).thenReturn(org.mockito.Mockito.mock(ModChannelHandler.class));
        registry = new ModConfigRegistry(plugin);
        tempDataFolder = plugin.getDataFolder().toPath();
    }

    @AfterEach
    void tearDown() {
        staticMock.close();
    }

    // ==================== 注册表 ====================

    @Test
    @DisplayName("白名单 6 项全部注册")
    void allEntriesRegistered() {
        List<ModConfigRegistry.ConfigEntry> entries = registry.entries();
        assertEquals(6, entries.size());
        assertNotNull(registry.find("cooldown_seconds"));
        assertNotNull(registry.find("max_history"));
        assertNotNull(registry.find("public_reply"));
        assertNotNull(registry.find("enable_trigger"));
        assertNotNull(registry.find("web_search"));
        assertNotNull(registry.find("suggestion"));
    }

    @Test
    @DisplayName("未知 key 返回 null")
    void unknownKeyReturnsNull() {
        assertNull(registry.find("not_exists"));
    }

    // ==================== int 校验 ====================

    @Test
    @DisplayName("int 类型：非法值返回 invalid_number")
    void intInvalidValue() {
        ModConfigRegistry.ConfigEntry entry = registry.find("cooldown_seconds");
        assertEquals("invalid_number", entry.apply("abc"));
        assertEquals("invalid_number", entry.apply(""));
    }

    @Test
    @DisplayName("int 类型：越界返回 out_of_range")
    void intOutOfRange() {
        ModConfigRegistry.ConfigEntry entry = registry.find("cooldown_seconds");
        assertEquals("out_of_range", entry.apply("-1"));
        assertEquals("out_of_range", entry.apply("301"));
    }

    @Test
    @DisplayName("int 类型：合法值返回 null（校验通过）")
    void intValidValue() {
        ModConfigRegistry.ConfigEntry entry = registry.find("cooldown_seconds");
        assertNull(entry.apply("10"));
    }

    @Test
    @DisplayName("max_history 合法值写回 + 生效推送给历史容器")
    void maxHistoryApplyPushesToConversationManager() {
        ModConfigRegistry.ConfigEntry entry = registry.find("max_history");
        assertNull(entry.apply("20"));
        // 写回应触发 ConversationManager.setMaxHistoryRounds
        verify(plugin.getConversationManager()).setMaxHistoryRounds(20);
    }

    // ==================== boolean 校验 ====================

    @Test
    @DisplayName("boolean 类型：非 true/false 返回 invalid_boolean")
    void booleanInvalidValue() {
        ModConfigRegistry.ConfigEntry entry = registry.find("public_reply");
        assertEquals("invalid_boolean", entry.apply("yes"));
        assertEquals("invalid_boolean", entry.apply("1"));
    }

    @Test
    @DisplayName("boolean 类型：大小写不敏感")
    void booleanCaseInsensitive() {
        ModConfigRegistry.ConfigEntry entry = registry.find("public_reply");
        assertNull(entry.apply("TRUE"));
        assertNull(entry.apply("False"));
    }

    // ==================== 写回 ====================

    @Test
    @DisplayName("web.yml 不存在时写回返回 write_failed")
    void webYmlMissingReturnsWriteFailed() {
        ModConfigRegistry.ConfigEntry entry = registry.find("web_search");
        assertEquals("write_failed", entry.apply("true"));
    }

    @Test
    @DisplayName("web.yml 存在时写回成功并返回 null")
    void webYmlWriteSuccess() throws Exception {
        Files.writeString(tempDataFolder.resolve("web.yml"), "search:\n  enabled: false\n");
        ModConfigRegistry.ConfigEntry entry = registry.find("web_search");
        assertNull(entry.apply("true"));
        String content = Files.readString(tempDataFolder.resolve("web.yml"));
        assertTrue(content.contains("enabled: true"), "web.yml 应写回 enabled: true，实际: " + content);
    }

    @Test
    @DisplayName("behavior.yml 写回成功")
    void behaviorYmlWriteSuccess() throws Exception {
        Files.writeString(tempDataFolder.resolve("behavior.yml"), "suggestion:\n  enabled: false\n");
        ModConfigRegistry.ConfigEntry entry = registry.find("suggestion");
        assertNull(entry.apply("true"));
        String content = Files.readString(tempDataFolder.resolve("behavior.yml"));
        assertTrue(content.contains("enabled: true"), "behavior.yml 应写回 enabled: true");
    }

    @Test
    @DisplayName("当前值读取：cooldown_seconds 读 configManager")
    void currentValueReadsConfig() {
        when(configManager.getCooldownSeconds()).thenReturn(42);
        ModConfigRegistry.ConfigEntry entry = registry.find("cooldown_seconds");
        assertEquals("42", entry.currentValue());
    }

    @Test
    @DisplayName("读取器抛异常时返回空串（不崩溃）")
    void currentValueExceptionSafe() {
        when(configManager.getCooldownSeconds()).thenThrow(new RuntimeException("boom"));
        ModConfigRegistry.ConfigEntry entry = registry.find("cooldown_seconds");
        assertEquals("", entry.currentValue());
    }
}
