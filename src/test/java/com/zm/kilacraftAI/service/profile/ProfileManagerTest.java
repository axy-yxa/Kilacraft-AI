package com.zm.kilacraftAI.service.profile;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.config.ConfigManager;
import com.zm.kilacraftAI.db.DatabaseManager;
import com.zm.kilacraftAI.model.profile.PlayerProfile;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * ProfileManager 单元测试（流程驱动 F9：画像摘要构建 + profile 注入）。
 *
 * <p>Tier 2，MockedStatic&lt;KilacraftAI&gt; + Mock ConfigManager。</p>
 *
 * @author Zm_Mmm
 * @since 2026-06-16
 */
class ProfileManagerTest {

    private ProfileManager manager;
    private MockedStatic<KilacraftAI> staticMock;
    private KilacraftAI plugin;
    private ConfigManager config;
    private UUID uuid;

    @BeforeEach
    void setUp() {
        config = mock(ConfigManager.class);
        plugin = mock(KilacraftAI.class);
        when(plugin.getConfigManager()).thenReturn(config);
        when(plugin.getLogger()).thenReturn(Logger.getGlobal());
        staticMock = mockStatic(KilacraftAI.class);
        staticMock.when(KilacraftAI::getInstance).thenReturn(plugin);
        DatabaseManager dbManager = mock(DatabaseManager.class);
        when(dbManager.getTablePrefix()).thenReturn("kca_");
        manager = new ProfileManager(plugin, dbManager);
        uuid = UUID.randomUUID();
    }

    @AfterEach
    void tearDown() { staticMock.close(); }

    @SuppressWarnings("unchecked")
    private void putInCache(PlayerProfile profile) throws Exception {
        Field f = ProfileManager.class.getDeclaredField("cache");
        f.setAccessible(true);
        Map<UUID, PlayerProfile> cache = (Map<UUID, PlayerProfile>) f.get(manager);
        cache.put(profile.getUuid(), profile);
    }

    private PlayerProfile profileWithData(Map<String, Object> data) {
        return PlayerProfile.builder().uuid(uuid).name("TestPlayer").extendedData(data).build();
    }

    // ========== buildProfileSummary ==========

    @Test
    @DisplayName("缓存无此玩家 → 空串")
    void noCache() {
        assertEquals("", manager.buildProfileSummary(uuid));
    }

    @Test
    @DisplayName("extendedData=null → 空串")
    void nullData() throws Exception {
        putInCache(PlayerProfile.builder().uuid(uuid).name("P").extendedData(null).build());
        assertEquals("", manager.buildProfileSummary(uuid));
    }

    @Test
    @DisplayName("extendedData=empty → 空串")
    void emptyData() throws Exception {
        putInCache(profileWithData(Map.of()));
        assertEquals("", manager.buildProfileSummary(uuid));
    }

    @Test
    @DisplayName("有游戏风格 → 摘要含对应字段")
    void hasPlaystyle() throws Exception {
        putInCache(profileWithData(Map.of("playstyle", "喜欢PVP")));
        String summary = manager.buildProfileSummary(uuid);
        assertTrue(summary.contains("喜欢PVP"), "应包含 playstyle 值: " + summary);
    }

    @Test
    @DisplayName("多维度 → 全部包含")
    void multipleDimensions() throws Exception {
        putInCache(profileWithData(Map.of(
            "playstyle", "PVP爱好者",
            "personality", "外向",
            "interests", "建筑"
        )));
        String summary = manager.buildProfileSummary(uuid);
        assertTrue(summary.contains("PVP爱好者"));
        assertTrue(summary.contains("外向"));
        assertTrue(summary.contains("建筑"));
    }

    @Test
    @DisplayName("仅旧字段（preferences）→ 兼容渲染")
    void legacyFields() throws Exception {
        putInCache(profileWithData(Map.of("preferences", "喜欢红色")));
        String summary = manager.buildProfileSummary(uuid);
        assertTrue(summary.contains("喜欢红色"), "应兼容旧字段 preferences: " + summary);
    }
}
