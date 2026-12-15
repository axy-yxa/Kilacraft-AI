package com.zm.kilacraftAI.common.util;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.enums.ConversationSourceEnum;
import com.zm.kilacraftAI.config.ConfigManager;
import com.zm.kilacraftAI.db.service.ConversationPersistenceService;
import com.zm.kilacraftAI.service.conversation.ConversationManager;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.lang.reflect.Field;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * AIRequestValidatorUtil 单元测试（流程驱动 F1：冷却时间算术 + 世界限制）。
 *
 * <p>Tier 2。MockedStatic&lt;KilacraftAI&gt; + Mock ConfigManager。</p>
 *
 * @author Zm_Mmm
 * @since 2026-06-16
 */
class AIRequestValidatorUtilTest {

    private AIRequestValidatorUtil validator;
    private ConfigManager config;
    private KilacraftAI plugin;
    private MockedStatic<KilacraftAI> staticMock;
    private UUID playerId;
    private long now;

    @BeforeEach
    void setUp() {
        config = mock(ConfigManager.class);
        plugin = mock(KilacraftAI.class);
        when(plugin.getConfigManager()).thenReturn(config);
        when(plugin.getLogger()).thenReturn(Logger.getGlobal());

        staticMock = mockStatic(KilacraftAI.class);
        staticMock.when(KilacraftAI::getInstance).thenReturn(plugin);

        validator = new AIRequestValidatorUtil(plugin);
        playerId = UUID.randomUUID();
        now = System.currentTimeMillis();
    }

    @AfterEach
    void tearDown() {
        staticMock.close();
    }

    @SuppressWarnings("unchecked")
    private Map<UUID, Long> cooldowns() throws Exception {
        Field f = AIRequestValidatorUtil.class.getDeclaredField("cooldowns");
        f.setAccessible(true);
        return (Map<UUID, Long>) f.get(validator);
    }

    // ========== isCooldownReady ==========

    @Test
    @DisplayName("cooldownSeconds=0 → 总是就绪")
    void cooldownDisabled() {
        when(config.getCooldownSeconds()).thenReturn(0);
        assertTrue(validator.isCooldownReady(playerId));
    }

    @Test
    @DisplayName("无历史记录 → 就绪")
    void noPreviousUse() {
        when(config.getCooldownSeconds()).thenReturn(30);
        assertTrue(validator.isCooldownReady(playerId));
    }

    @Test
    @DisplayName("冷却中 → 不就绪")
    void inCooldown() throws Exception {
        when(config.getCooldownSeconds()).thenReturn(30);
        cooldowns().put(playerId, now - 10_000); // 10 seconds ago, 30s cooldown
        assertFalse(validator.isCooldownReady(playerId));
    }

    @Test
    @DisplayName("冷却刚过期 → 就绪")
    void cooldownExpired() throws Exception {
        when(config.getCooldownSeconds()).thenReturn(10);
        cooldowns().put(playerId, now - 11_000); // 11 seconds ago, 10s cooldown
        assertTrue(validator.isCooldownReady(playerId));
    }

    @Test
    @DisplayName("cooldownSeconds<0 → 就绪")
    void negativeCooldown() {
        when(config.getCooldownSeconds()).thenReturn(-1);
        assertTrue(validator.isCooldownReady(playerId));
    }

    // ========== getRemainingCooldownSeconds ==========

    @Test
    @DisplayName("无冷却配置 → 0")
    void remainingCooldownDisabled() {
        when(config.getCooldownSeconds()).thenReturn(0);
        assertEquals(0, validator.getRemainingCooldownSeconds(playerId));
    }

    @Test
    @DisplayName("无历史记录 → 0")
    void remainingNoHistory() {
        when(config.getCooldownSeconds()).thenReturn(30);
        assertEquals(0, validator.getRemainingCooldownSeconds(playerId));
    }

    @Test
    @DisplayName("冷却还剩 ~20 秒")
    void remainingInCooldown() throws Exception {
        when(config.getCooldownSeconds()).thenReturn(30);
        cooldowns().put(playerId, now - 8_000); // 8s ago, 30s cooldown → 22s left
        long remaining = validator.getRemainingCooldownSeconds(playerId);
        assertTrue(remaining >= 21 && remaining <= 23, "剩余应在 21-23 秒范围内: " + remaining);
    }

    @Test
    @DisplayName("冷却已过期 → 0")
    void remainingExpired() throws Exception {
        when(config.getCooldownSeconds()).thenReturn(5);
        cooldowns().put(playerId, now - 10_000);
        assertEquals(0, validator.getRemainingCooldownSeconds(playerId));
    }

    // ========== startCooldown ==========

    @Test
    @DisplayName("startCooldown → 记录时间戳")
    void startCooldownRecordsTimestamp() throws Exception {
        validator.startCooldown(playerId);
        assertTrue(cooldowns().containsKey(playerId));
        Long ts = cooldowns().get(playerId);
        assertNotNull(ts);
        assertTrue(ts <= System.currentTimeMillis());
        assertTrue(ts >= now - 50, "时间戳应接近 startCooldown 调用时间");
    }

    @Test
    @DisplayName("startCooldown 后 → isCooldownReady=false")
    void startCoolDownThenNotReady() {
        when(config.getCooldownSeconds()).thenReturn(300);
        validator.startCooldown(playerId);
        assertFalse(validator.isCooldownReady(playerId));
    }

    // ========== isPluginCommandCooldownReady ==========

    @Test
    @DisplayName("pluginsCooldown=-1 → 委托普通冷却")
    void pluginDelegatesToNormal() {
        when(config.getCooldownSeconds()).thenReturn(60);
        when(config.getPluginsCooldownSeconds()).thenReturn(-1);
        // 无历史 → 普通冷却也返回 true
        assertTrue(validator.isPluginCommandCooldownReady(playerId));
    }

    @Test
    @DisplayName("pluginsCooldown=0 → 就绪")
    void pluginCooldownDisabled() {
        when(config.getPluginsCooldownSeconds()).thenReturn(0);
        assertTrue(validator.isPluginCommandCooldownReady(playerId));
    }

    @Test
    @DisplayName("插件命令独立冷却（60s）→ 不共享普通冷却")
    void pluginCooldownIndependent() throws Exception {
        when(config.getCooldownSeconds()).thenReturn(10);
        when(config.getPluginsCooldownSeconds()).thenReturn(60);
        cooldowns().put(playerId, now - 15_000); // 15s ago → 10s 冷却已过期, 60s 冷却中

        assertTrue(validator.isCooldownReady(playerId)); // 10s 已过期 → ready
        assertFalse(validator.isPluginCommandCooldownReady(playerId)); // 60s 冷却中 → not ready
    }

    // ========== getPluginCommandRemainingCooldownSeconds ==========

    @Test
    @DisplayName("pluginsCooldown=-1 → 委托")
    void pluginRemainingDelegates() {
        when(config.getCooldownSeconds()).thenReturn(30);
        when(config.getPluginsCooldownSeconds()).thenReturn(-1);
        assertEquals(0, validator.getPluginCommandRemainingCooldownSeconds(playerId));
    }

    @Test
    @DisplayName("pluginsCooldown 独立剩余计算")
    void pluginRemainingIndependent() throws Exception {
        when(config.getPluginsCooldownSeconds()).thenReturn(30);
        cooldowns().put(playerId, now - 5_000); // 5s ago, 30s cooldown
        long remaining = validator.getPluginCommandRemainingCooldownSeconds(playerId);
        assertTrue(remaining >= 24 && remaining <= 26, "应剩余 ~25s: " + remaining);
    }

    // ========== canUseAIInWorld ==========

    private Player mockPlayerInWorld(String worldName) {
        World world = mock(World.class);
        when(world.getName()).thenReturn(worldName);
        Player p = mock(Player.class);
        when(p.getWorld()).thenReturn(world);
        return p;
    }

    @Test
    @DisplayName("allowedWorlds 为空 → 所有世界允许")
    void allowedEmptyAllAllowed() {
        when(config.getAllowedWorlds()).thenReturn(List.of());
        when(config.getBannedWorlds()).thenReturn(List.of());
        assertTrue(validator.canUseAIInWorld(mockPlayerInWorld("world")));
        assertTrue(validator.canUseAIInWorld(mockPlayerInWorld("world_nether")));
    }

    @Test
    @DisplayName("allowedWorlds 非空 → 仅允许列表内")
    void allowedRestrictive() {
        when(config.getAllowedWorlds()).thenReturn(List.of("world", "spawn"));
        when(config.getBannedWorlds()).thenReturn(List.of());
        assertTrue(validator.canUseAIInWorld(mockPlayerInWorld("world")));
        assertFalse(validator.canUseAIInWorld(mockPlayerInWorld("world_nether")));
    }

    @Test
    @DisplayName("bannedWorlds 优先级高于 allowedWorlds")
    void bannedOverridesAllowed() {
        when(config.getAllowedWorlds()).thenReturn(List.of("world", "world_nether"));
        when(config.getBannedWorlds()).thenReturn(List.of("world_nether"));
        assertTrue(validator.canUseAIInWorld(mockPlayerInWorld("world")));
        assertFalse(validator.canUseAIInWorld(mockPlayerInWorld("world_nether")));
    }

    @Test
    @DisplayName("bannedWorlds 非空 → 禁止列表内，其余允许")
    void bannedOnly() {
        when(config.getAllowedWorlds()).thenReturn(List.of());
        when(config.getBannedWorlds()).thenReturn(List.of("pvp_arena"));
        assertTrue(validator.canUseAIInWorld(mockPlayerInWorld("world")));
        assertFalse(validator.canUseAIInWorld(mockPlayerInWorld("pvp_arena")));
    }

    // ========== saveToHistory ==========

    private ConversationManager mockConversationManager() {
        ConversationManager cm = mock(ConversationManager.class);
        when(plugin.getConversationManager()).thenReturn(cm);
        return cm;
    }

    private ConversationPersistenceService mockPersistence() {
        ConversationPersistenceService ps = mock(ConversationPersistenceService.class);
        when(plugin.getPersistenceService()).thenReturn(ps);
        return ps;
    }

    @Test
    @DisplayName("maxHistory=0 → 不保存")
    void saveMaxHistoryZero() {
        when(config.getMaxHistory()).thenReturn(0);
        Deque<ConversationManager.Message> history = new ArrayDeque<>();
        validator.saveToHistory(history, "hello", "hi", playerId, "default", ConversationSourceEnum.CHAT);
        assertTrue(history.isEmpty(), "maxHistory=0 时不应添加任何消息");
    }

    @Test
    @DisplayName("maxHistory<0 → 不保存")
    void saveMaxHistoryNegative() {
        when(config.getMaxHistory()).thenReturn(-1);
        Deque<ConversationManager.Message> history = new ArrayDeque<>();
        validator.saveToHistory(history, "hello", "hi", playerId, "default");
        assertTrue(history.isEmpty());
    }

    @Test
    @DisplayName("history=null → 不抛异常")
    void saveNullHistory() {
        when(config.getMaxHistory()).thenReturn(10);
        assertDoesNotThrow(() -> validator.saveToHistory(null, "hello", "hi", playerId, "default"));
    }

    @Test
    @DisplayName("正常保存：添加 2 条消息（user + assistant）")
    void saveAddsTwoMessages() {
        when(config.getMaxHistory()).thenReturn(10);
        mockConversationManager();
        Deque<ConversationManager.Message> history = new ArrayDeque<>();
        validator.saveToHistory(history, "hello", "hi there", playerId, "default");
        assertEquals(2, history.size());
        var first = history.pollFirst();
        assertEquals("user", first.role);
        assertEquals("hello", first.content);
        var second = history.pollFirst();
        assertEquals("assistant", second.role);
        assertEquals("hi there", second.content);
    }

    @Test
    @DisplayName("超限截断：maxHistory=2 → 保留最近 4 条（2 轮）")
    void saveTrimsExcess() {
        when(config.getMaxHistory()).thenReturn(2); // 最多 4 条消息
        mockConversationManager();
        Deque<ConversationManager.Message> history = new ArrayDeque<>();
        // 预填 4 条旧消息（2 轮）
        history.add(new ConversationManager.Message("user", "old1"));
        history.add(new ConversationManager.Message("assistant", "old2"));
        history.add(new ConversationManager.Message("user", "old3"));
        history.add(new ConversationManager.Message("assistant", "old4"));
        assertEquals(4, history.size());

        // 新增一轮对话 → 应移除最旧 2 条，保留最近 4 条
        validator.saveToHistory(history, "new", "new_ai", playerId, "default");
        assertEquals(4, history.size());
        var first = history.pollFirst();
        assertEquals("old3", first.content); // old1, old2 被移除
    }

    @Test
    @DisplayName("playerId=null → 不持久化到 DB，不保存缓存")
    void saveNullPlayerId() {
        when(config.getMaxHistory()).thenReturn(10);
        ConversationPersistenceService ps = mockPersistence();
        Deque<ConversationManager.Message> history = new ArrayDeque<>();
        validator.saveToHistory(history, "hello", "hi", null, "default", ConversationSourceEnum.CHAT);
        assertEquals(2, history.size()); // 消息仍在内存中
        verify(ps, never()).submit(any(), anyString(), anyString(), anyString(), anyString(), any(), anyLong(), anyLong());
    }

    @Test
    @DisplayName("source=null → 不持久化到 DB")
    void saveNullSource() {
        when(config.getMaxHistory()).thenReturn(10);
        ConversationPersistenceService ps = mockPersistence();
        mockConversationManager();
        Deque<ConversationManager.Message> history = new ArrayDeque<>();
        validator.saveToHistory(history, "hello", "hi", playerId, "default", null);
        assertEquals(2, history.size());
        verify(ps, never()).submit(any(), anyString(), anyString(), anyString(), anyString(), any(), anyLong(), anyLong());
    }

    @Test
    @DisplayName("完整保存：缓存 + 持久化")
    void saveFull() {
        when(config.getMaxHistory()).thenReturn(10);
        ConversationManager cm = mockConversationManager();
        ConversationPersistenceService ps = mockPersistence();
        Deque<ConversationManager.Message> history = new ArrayDeque<>();

        validator.saveToHistory(history, "hello", "hi", playerId, "default", ConversationSourceEnum.CHAT);
        assertEquals(2, history.size());
        verify(cm).saveLatestAIResponse(playerId, "default", "hi");
        verify(ps).submit(eq(playerId), eq("user"), eq("hello"), eq("default"), anyString(), isNull(), eq(0L), eq(0L));
        // 8 参全量（trace=null + elapsedMs=0 + sessionId=0 旁路桶）
        verify(ps).submit(eq(playerId), eq("assistant"), eq("hi"), eq("default"), anyString(), isNull(), eq(0L), eq(0L));
    }
}
