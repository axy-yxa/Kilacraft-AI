package com.zm.kilacraftAI.skills.framework;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.compat.folia.FoliaCompat;
import com.zm.kilacraftAI.config.ConfigManager;
import com.zm.kilacraftAI.db.DatabaseManager;
import com.zm.kilacraftAI.db.dao.PlayerProfileDao;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.sql.Connection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * SkillSecurityFilter 单元测试（全面覆盖 + 安全探测）。
 *
 * <p>覆盖 sanitize 全分支、token 扫描、cleanupExpired 全路径、preload 守卫与 DB 路径、
 * 事件驱动的缓存更新，以及对潜在绕过点（大小写、超长名、特殊字符）的安全探测。</p>
 *
 * @author Zm_Mmm
 * @since 2026-06-16
 */
class SkillSecurityFilterTest {

    // mockStatic(KilacraftAI) 创建开销极大（byte-buddy 类重定义），42 个测试共享一份
    private static MockedStatic<KilacraftAI> kilacraftStatic;
    private static Player caller;
    private static ConfigManager configManager;
    private static KilacraftAI plugin;

    @SuppressWarnings("unchecked")
    private Set<String> onlineNames() throws Exception {
        return (Set<String>) staticField("ONLINE_PLAYER_NAMES");
    }
    @SuppressWarnings("unchecked")
    private Map<String, Long> recentNames() throws Exception {
        return (Map<String, Long>) staticField("RECENT_PLAYER_NAMES");
    }
    private static Object staticField(String name) throws Exception {
        Field f = SkillSecurityFilter.class.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(null);
    }
    private void invokePreload() throws Exception {
        Method m = SkillSecurityFilter.class.getDeclaredMethod("preloadRecentPlayers");
        m.setAccessible(true);
        m.invoke(null);
    }
    private SkillSecurityFilter newFilter() throws Exception {
        java.lang.reflect.Constructor<SkillSecurityFilter> c = SkillSecurityFilter.class.getDeclaredConstructor();
        c.setAccessible(true);
        return c.newInstance();
    }

    @BeforeAll
    static void setUpClass() {
        caller = mock(Player.class);
        when(caller.getName()).thenReturn("Caller");
        configManager = mock(ConfigManager.class);
        plugin = mock(KilacraftAI.class);
        when(plugin.getConfigManager()).thenReturn(configManager);
        when(plugin.getLogger()).thenReturn(Logger.getGlobal());
        kilacraftStatic = mockStatic(KilacraftAI.class);
        kilacraftStatic.when(KilacraftAI::getInstance).thenReturn(plugin);
    }

    @BeforeEach
    void resetState() throws Exception {
        onlineNames().clear();
        recentNames().clear();
        @SuppressWarnings("unchecked")
        Map<UUID, String> uuidMap = (Map<UUID, String>) staticField("ONLINE_UUID_TO_NAME");
        uuidMap.clear();
        // 重置为默认 stub（各测试可覆盖）
        kilacraftStatic.when(KilacraftAI::getInstance).thenReturn(plugin);
        when(configManager.isSecurityPlayerIsolationEnabled()).thenReturn(true);
        when(configManager.getSecurityAllowedActions()).thenReturn(List.of("market_action.transfer_money"));
    }

    @AfterAll
    static void tearDownClass() { kilacraftStatic.close(); }

    private Map<String, String> map(String k, String v) {
        Map<String, String> m = new HashMap<>();
        m.put(k, v);
        return m;
    }

    // ========== 边界与守卫 ==========

    @Test
    @DisplayName("null 上下文 → 返回 null")
    void nullContext() {
        assertNull(SkillSecurityFilter.sanitize("bukkit", "get", null));
    }

    @Test
    @DisplayName("非玩家上下文（控制台）→ 原样返回")
    void consoleContext() {
        SkillContext ctx = new SkillContext(null, "get", map("target", "Other"));
        Map<String, String> r = SkillSecurityFilter.sanitize("bukkit", "get", ctx);
        assertEquals("Other", r.get("target"));
    }

    @Test
    @DisplayName("空 entities → 原样返回")
    void emptyEntities() {
        SkillContext ctx = new SkillContext(caller, "get", new HashMap<>());
        Map<String, String> r = SkillSecurityFilter.sanitize("bukkit", "get", ctx);
        assertTrue(r.isEmpty());
    }

    @Test
    @DisplayName("功能关闭 → 不消毒")
    void featureDisabled() throws Exception {
        when(configManager.isSecurityPlayerIsolationEnabled()).thenReturn(false);
        onlineNames().add("Other");
        SkillContext ctx = new SkillContext(caller, "get", map("target", "Other"));
        Map<String, String> r = SkillSecurityFilter.sanitize("bukkit", "get", ctx);
        assertEquals("Other", r.get("target"));
    }

    @Test
    @DisplayName("value 为 null 或空串 → 跳过（不抛异常）")
    void nullOrEmptyValue() {
        Map<String, String> entities = new HashMap<>();
        entities.put("a", null);
        entities.put("b", "");
        SkillContext ctx = new SkillContext(caller, "get", entities);
        Map<String, String> r = SkillSecurityFilter.sanitize("bukkit", "get", ctx);
        assertNull(r.get("a"));
        assertEquals("", r.get("b"));
    }

    // ========== 单值扫描 ==========

    @Test
    @DisplayName("值=自己 → 放行")
    void ownName() {
        SkillContext ctx = new SkillContext(caller, "get", map("target", "Caller"));
        assertEquals("Caller", SkillSecurityFilter.sanitize("bukkit", "get", ctx).get("target"));
    }

    @Test
    @DisplayName("值不符合玩家名格式 → 放行")
    void nonPlayerNameFormat() {
        SkillContext ctx = new SkillContext(caller, "get", map("item", "GRASS_BLOCK"));
        assertEquals("GRASS_BLOCK", SkillSecurityFilter.sanitize("bukkit", "get", ctx).get("item"));
    }

    @Test
    @DisplayName("值=未知玩家 → 放行")
    void unknownPlayer() {
        SkillContext ctx = new SkillContext(caller, "get", map("target", "Stranger"));
        assertEquals("Stranger", SkillSecurityFilter.sanitize("bukkit", "get", ctx).get("target"));
    }

    @Test
    @DisplayName("值=其他在线玩家、非白名单 → 消毒")
    void onlineOtherSanitized() throws Exception {
        onlineNames().add("Other");
        SkillContext ctx = new SkillContext(caller, "get", map("target", "Other"));
        assertEquals("Caller", SkillSecurityFilter.sanitize("bukkit", "get_inventory", ctx).get("target"));
    }

    @Test
    @DisplayName("值=其他在线玩家、白名单 action → 放行")
    void whitelistedActionPassThrough() throws Exception {
        onlineNames().add("Victim");
        SkillContext ctx = new SkillContext(caller, "transfer_money", map("target_player", "Victim"));
        assertEquals("Victim", SkillSecurityFilter.sanitize("market_action", "transfer_money", ctx).get("target_player"));
    }

    @Test
    @DisplayName("值=其他在线玩家、技能级白名单 → 放行")
    void whitelistedSkillLevel() throws Exception {
        onlineNames().add("Victim");
        when(configManager.getSecurityAllowedActions()).thenReturn(List.of("trusted_skill"));
        SkillContext ctx = new SkillContext(caller, "any", map("target", "Victim"));
        assertEquals("Victim", SkillSecurityFilter.sanitize("trusted_skill", "any", ctx).get("target"));
    }

    @Test
    @DisplayName("值=近期离线玩家、非白名单 → 消毒（H3 核心）")
    void recentOfflineSanitized() throws Exception {
        recentNames().put("Offline", System.currentTimeMillis());
        SkillContext ctx = new SkillContext(caller, "query", map("target", "Offline"));
        assertEquals("Caller", SkillSecurityFilter.sanitize("cmi", "query_player_info", ctx).get("target"));
    }

    @Test
    @DisplayName("值=近期离线玩家、白名单 → 放行")
    void recentOfflineWhitelisted() throws Exception {
        recentNames().put("Friend", System.currentTimeMillis());
        SkillContext ctx = new SkillContext(caller, "transfer_money", map("target_player", "Friend"));
        assertEquals("Friend", SkillSecurityFilter.sanitize("market_action", "transfer_money", ctx).get("target_player"));
    }

    @Test
    @DisplayName("多 entity 混合：消毒命中项，保留其余")
    void sanitizeMixedEntities() throws Exception {
        onlineNames().add("Other");
        Map<String, String> entities = new HashMap<>();
        entities.put("target", "Other");
        entities.put("item", "GRASS_BLOCK");
        entities.put("self", "Caller");
        SkillContext ctx = new SkillContext(caller, "get", entities);
        Map<String, String> r = SkillSecurityFilter.sanitize("bukkit", "get", ctx);
        assertEquals("Caller", r.get("target"));
        assertEquals("GRASS_BLOCK", r.get("item"));
        assertEquals("Caller", r.get("self"));
    }

    // ========== 复合值 token 扫描（M7）==========

    @Test
    @DisplayName("命令含其他玩家 token → token 消毒")
    void compositeCommandSanitized() throws Exception {
        onlineNames().add("Other");
        SkillContext ctx = new SkillContext(caller, "run", map("command", "tpa Other"));
        assertEquals("tpa Caller", SkillSecurityFilter.sanitize("custom", "run", ctx).get("command"));
    }

    @Test
    @DisplayName("命令、技能级白名单 → 放行")
    void compositeCommandSkillWhitelisted() throws Exception {
        onlineNames().add("Other");
        when(configManager.getSecurityAllowedActions()).thenReturn(List.of("custom"));
        SkillContext ctx = new SkillContext(caller, "run", map("command", "tpa Other"));
        assertEquals("tpa Other", SkillSecurityFilter.sanitize("custom", "run", ctx).get("command"));
    }

    @Test
    @DisplayName("命令 token=自己 → 不替换")
    void compositeCommandSelfToken() throws Exception {
        onlineNames().add("Other");
        SkillContext ctx = new SkillContext(caller, "run", map("command", "tpa Caller"));
        assertEquals("tpa Caller", SkillSecurityFilter.sanitize("custom", "run", ctx).get("command"));
    }

    @Test
    @DisplayName("命令 token=未知/物品常量 → 不替换")
    void compositeCommandUnknownToken() throws Exception {
        onlineNames().add("Other");
        SkillContext ctx = new SkillContext(caller, "run", map("command", "give Caller DIAMOND 64"));
        assertEquals("give Caller DIAMOND 64", SkillSecurityFilter.sanitize("custom", "run", ctx).get("command"));
    }

    @Test
    @DisplayName("命令 token 带引号 → 替换核心，保留首尾标点")
    void compositeCommandPunctuationPreserved() throws Exception {
        onlineNames().add("Other");
        SkillContext ctx = new SkillContext(caller, "run", map("command", "say \"Other\" hi"));
        assertEquals("say \"Caller\" hi", SkillSecurityFilter.sanitize("custom", "run", ctx).get("command"));
    }

    @Test
    @DisplayName("命令无其他玩家 → 原样（sanitizeCommandTokens 返回 null）")
    void compositeCommandNoPlayer() {
        SkillContext ctx = new SkillContext(caller, "run", map("command", "time set day"));
        assertEquals("time set day", SkillSecurityFilter.sanitize("custom", "run", ctx).get("command"));
    }

    @Test
    @DisplayName("命令 token 全标点 → 不匹配 TOKEN_PARTS，不替换")
    void compositeCommandPunctuationOnlyToken() throws Exception {
        onlineNames().add("Other");
        SkillContext ctx = new SkillContext(caller, "run", map("command", "say !!! end"));
        assertEquals("say !!! end", SkillSecurityFilter.sanitize("custom", "run", ctx).get("command"));
    }

    // ========== 安全探测（潜在绕过点）==========

    @Test
    @DisplayName("[安全探测] 大小写差异：'other' 不匹配在线 'Other' → 当前放行（记录潜在绕过）")
    void caseSensitivityProbe() throws Exception {
        onlineNames().add("Other");
        SkillContext ctx = new SkillContext(caller, "get", map("target", "other"));
        Map<String, String> r = SkillSecurityFilter.sanitize("bukkit", "get_inventory", ctx);
        // 当前 isKnownPlayer 大小写敏感：'other' 未命中 'Other' → 放行。
        // 隐患：Bukkit getPlayer 通常大小写不敏感，小写变体可能仍定位到目标玩家。
        assertEquals("other", r.get("target"));
    }

    @Test
    @DisplayName("[安全探测] 超长名（>16 字符）不匹配玩家名格式 → 放行")
    void oversizeNameProbe() {
        String longName = "ThisNameIsWayTooLong1234567890";
        SkillContext ctx = new SkillContext(caller, "get", map("target", longName));
        assertEquals(longName, SkillSecurityFilter.sanitize("bukkit", "get", ctx).get("target"));
    }

    @Test
    @DisplayName("[安全探测] 玩家名内嵌特殊字符 → 不匹配格式，放行")
    void specialCharProbe() {
        SkillContext ctx = new SkillContext(caller, "get", map("target", "Oth;er"));
        assertEquals("Oth;er", SkillSecurityFilter.sanitize("bukkit", "get", ctx).get("target"));
    }

    // ========== getAllowedActions 守卫 ==========

    @Test
    @DisplayName("白名单配置为空 → 所有跨玩家 action 均消毒")
    void emptyAllowedActionsSanitizesAll() throws Exception {
        when(configManager.getSecurityAllowedActions()).thenReturn(List.of());
        onlineNames().add("Other");
        SkillContext ctx = new SkillContext(caller, "tp", map("target_player", "Other"));
        assertEquals("Caller", SkillSecurityFilter.sanitize("cmi", "send_tp_request", ctx).get("target_player"));
    }

    // ========== 事件驱动缓存更新 ==========

    @Test
    @DisplayName("onPlayerJoin 更新在线、UUID 映射与近期缓存")
    void onPlayerJoinUpdatesCache() throws Exception {
        SkillSecurityFilter filter = newFilter();
        Player p = mock(Player.class);
        when(p.getName()).thenReturn("Joiner");
        UUID uid = UUID.randomUUID();
        when(p.getUniqueId()).thenReturn(uid);
        PlayerJoinEvent event = mock(PlayerJoinEvent.class);
        when(event.getPlayer()).thenReturn(p);

        filter.onPlayerJoin(event);

        assertTrue(onlineNames().contains("Joiner"));
        assertTrue(recentNames().containsKey("Joiner"));
        assertEquals("Joiner", SkillSecurityFilter.getOnlineUuidToName().get(uid));
    }

    @Test
    @DisplayName("onPlayerQuit 移除在线、保留近期缓存（记录活跃时间）")
    void onPlayerQuitKeepsRecent() throws Exception {
        SkillSecurityFilter filter = newFilter();
        onlineNames().add("Quitter");
        recentNames().put("Quitter", 1L);
        Player p = mock(Player.class);
        when(p.getName()).thenReturn("Quitter");
        UUID uid = UUID.randomUUID();
        when(p.getUniqueId()).thenReturn(uid);
        PlayerQuitEvent event = mock(PlayerQuitEvent.class);
        when(event.getPlayer()).thenReturn(p);

        filter.onPlayerQuit(event);

        assertFalse(onlineNames().contains("Quitter"));
        assertTrue(recentNames().containsKey("Quitter"));
    }

    // ========== 初始化快照 ==========

    @Test
    @DisplayName("createAndInit 清空旧缓存后用在线玩家重新填充")
    void createAndInitClearsAndRefills() throws Exception {
        onlineNames().add("Stale");
        recentNames().put("Stale", 1L);
        Player p1 = mock(Player.class);
        when(p1.getName()).thenReturn("Fresh");
        UUID uid = UUID.randomUUID();
        when(p1.getUniqueId()).thenReturn(uid);
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getOnlinePlayers).thenReturn(List.of(p1));
            SkillSecurityFilter.createAndInit();
        }
        assertFalse(onlineNames().contains("Stale"));
        assertFalse(recentNames().containsKey("Stale"));
        assertTrue(onlineNames().contains("Fresh"));
        assertEquals("Fresh", SkillSecurityFilter.getOnlineUuidToName().get(uid));
    }

    @Test
    @DisplayName("getOnlineUuidToName 返回不可修改快照")
    void getOnlineUuidToNameImmutable() throws Exception {
        UUID uid = UUID.randomUUID();
        @SuppressWarnings("unchecked")
        Map<UUID, String> uuidMap = (Map<UUID, String>) staticField("ONLINE_UUID_TO_NAME");
        uuidMap.clear();
        uuidMap.put(uid, "Bob");
        Map<UUID, String> snap = SkillSecurityFilter.getOnlineUuidToName();
        assertEquals("Bob", snap.get(uid));
        assertThrows(UnsupportedOperationException.class, () -> snap.put(UUID.randomUUID(), "x"));
    }

    // ========== preloadRecentPlayers ==========

    @Test
    @DisplayName("preload：plugin=null → 跳过")
    void preloadPluginNullNoOp() throws Exception {
        kilacraftStatic.when(KilacraftAI::getInstance).thenReturn(null);
        invokePreload();
    }

    @Test
    @DisplayName("preload：configManager=null → 跳过")
    void preloadConfigManagerNullNoOp() throws Exception {
        KilacraftAI p = mock(KilacraftAI.class);
        when(p.getConfigManager()).thenReturn(null);
        kilacraftStatic.when(KilacraftAI::getInstance).thenReturn(p);
        invokePreload();
    }

    @Test
    @DisplayName("preload：开关关闭 → 跳过")
    void preloadDisabledNoOp() throws Exception {
        when(configManager.isSecurityOfflineCachePreload()).thenReturn(false);
        invokePreload();
    }

    @Test
    @DisplayName("preload：dbManager=null → 跳过")
    void preloadDbManagerNullNoOp() throws Exception {
        when(configManager.isSecurityOfflineCachePreload()).thenReturn(true);
        when(plugin.getDatabaseManager()).thenReturn(null);
        invokePreload();
    }

    @Test
    @DisplayName("preload：正常路径填充缓存（mock DAO + 同步执行）")
    void preloadNormalFillsCache() throws Exception {
        when(configManager.isSecurityOfflineCachePreload()).thenReturn(true);
        when(configManager.getSecurityOfflineCachePreloadDays()).thenReturn(7);
        when(configManager.getSecurityOfflineCacheMaxSize()).thenReturn(100);
        DatabaseManager dbMgr = mock(DatabaseManager.class);
        Connection conn = mock(Connection.class);
        when(dbMgr.getConnection()).thenReturn(conn);
        when(dbMgr.getTablePrefix()).thenReturn("kca_");
        when(plugin.getDatabaseManager()).thenReturn(dbMgr);

        ExecutorService syncExec = mock(ExecutorService.class);
        when(syncExec.submit(any(Runnable.class))).thenAnswer(inv -> {
            ((Runnable) inv.getArgument(0)).run();
            return mock(Future.class);
        });

        try (MockedStatic<FoliaCompat> fc = mockStatic(FoliaCompat.class);
             MockedConstruction<PlayerProfileDao> mc = mockConstruction(PlayerProfileDao.class, (dao, ctx) -> {
                 when(dao.queryTopActive(any(), anyLong(), anyString(), anyInt())).thenReturn(List.of(
                     new PlayerProfileDao.TopActivePlayer(UUID.randomUUID(), "Alice", 1, 0, 0),
                     new PlayerProfileDao.TopActivePlayer(UUID.randomUUID(), null, 0, 0, 0)
                 ));
             })) {
            fc.when(FoliaCompat::getIOPool).thenReturn(syncExec);
            invokePreload();
            assertTrue(recentNames().containsKey("Alice"));
            assertFalse(recentNames().containsKey("null"), "null 名称应被跳过");
        }
    }

    @Test
    @DisplayName("preload：DB 异常被捕获（不向上抛出）")
    void preloadDbExceptionHandled() throws Exception {
        when(configManager.isSecurityOfflineCachePreload()).thenReturn(true);
        when(configManager.getSecurityOfflineCachePreloadDays()).thenReturn(7);
        when(configManager.getSecurityOfflineCacheMaxSize()).thenReturn(100);
        DatabaseManager dbMgr = mock(DatabaseManager.class);
        Connection conn = mock(Connection.class);
        when(dbMgr.getConnection()).thenReturn(conn);
        when(dbMgr.getTablePrefix()).thenReturn("kca_");
        when(plugin.getDatabaseManager()).thenReturn(dbMgr);

        ExecutorService syncExec = mock(ExecutorService.class);
        when(syncExec.submit(any(Runnable.class))).thenAnswer(inv -> {
            ((Runnable) inv.getArgument(0)).run();
            return mock(Future.class);
        });

        try (MockedStatic<FoliaCompat> fc = mockStatic(FoliaCompat.class);
             MockedConstruction<PlayerProfileDao> mc = mockConstruction(PlayerProfileDao.class, (dao, ctx) -> {
                 when(dao.queryTopActive(any(), anyLong(), anyString(), anyInt()))
                     .thenThrow(new java.sql.SQLException("db down"));
             })) {
            fc.when(FoliaCompat::getIOPool).thenReturn(syncExec);
            invokePreload(); // 应被 catch，不抛
        }
    }

    // ========== cleanupExpired ==========

    @Nested
    @DisplayName("cleanupExpired - 缓存淘汰")
    class CleanupExpired {

        @Test
        @DisplayName("TTL 淘汰：清理过期，保留未过期")
        void ttlEviction() throws Exception {
            when(configManager.getSecurityOfflineCacheTtlMinutes()).thenReturn(30);
            when(configManager.getSecurityOfflineCacheMaxSize()).thenReturn(5000);
            long now = System.currentTimeMillis();
            recentNames().put("Old", now - 31L * 60_000);
            recentNames().put("New", now);
            assertEquals(1, SkillSecurityFilter.cleanupExpired());
            assertFalse(recentNames().containsKey("Old"));
            assertTrue(recentNames().containsKey("New"));
        }

        @Test
        @DisplayName("全部过期 → 全部清理")
        void allExpired() throws Exception {
            when(configManager.getSecurityOfflineCacheTtlMinutes()).thenReturn(30);
            when(configManager.getSecurityOfflineCacheMaxSize()).thenReturn(5000);
            long old = System.currentTimeMillis() - 100_000_000L;
            recentNames().put("A", old);
            recentNames().put("B", old);
            assertEquals(2, SkillSecurityFilter.cleanupExpired());
            assertTrue(recentNames().isEmpty());
        }

        @Test
        @DisplayName("空缓存 → 返回 0")
        void emptyCache() {
            when(configManager.getSecurityOfflineCacheTtlMinutes()).thenReturn(30);
            when(configManager.getSecurityOfflineCacheMaxSize()).thenReturn(5000);
            assertEquals(0, SkillSecurityFilter.cleanupExpired());
        }

        @Test
        @DisplayName("上限淘汰：max_size=1 仅保留最新")
        void maxSizeOne() throws Exception {
            when(configManager.getSecurityOfflineCacheTtlMinutes()).thenReturn(30);
            when(configManager.getSecurityOfflineCacheMaxSize()).thenReturn(1);
            long now = System.currentTimeMillis();
            recentNames().put("A", now - 3000);
            recentNames().put("B", now - 1000);
            SkillSecurityFilter.cleanupExpired();
            assertTrue(recentNames().size() <= 1);
            assertTrue(recentNames().containsKey("B"));
        }

        @Test
        @DisplayName("configManager=null → 返回 0")
        void configManagerNullReturnsZero() {
            KilacraftAI p = mock(KilacraftAI.class);
            when(p.getConfigManager()).thenReturn(null);
            kilacraftStatic.when(KilacraftAI::getInstance).thenReturn(p);
            assertEquals(0, SkillSecurityFilter.cleanupExpired());
        }

        @Test
        @DisplayName("getInstance()=null → 返回 0")
        void nullInstanceSafe() {
            kilacraftStatic.when(KilacraftAI::getInstance).thenReturn(null);
            assertEquals(0, SkillSecurityFilter.cleanupExpired());
        }

        @Test
        @DisplayName("热重载模拟：改 ttl 后下次 cleanup 立即生效")
        void hotReloadTtlChangeTakesEffect() throws Exception {
            when(configManager.getSecurityOfflineCacheMaxSize()).thenReturn(5000);
            long now = System.currentTimeMillis();
            // 初始：ttl=30min，条目刚好过期
            when(configManager.getSecurityOfflineCacheTtlMinutes()).thenReturn(30);
            recentNames().put("X", now - 31L * 60_000);
            assertEquals(1, SkillSecurityFilter.cleanupExpired());
            assertFalse(recentNames().containsKey("X"));
            // 模拟热重载：改为 ttl=60min，同一时间戳变为未过期
            recentNames().put("Y", now - 31L * 60_000);
            when(configManager.getSecurityOfflineCacheTtlMinutes()).thenReturn(60);
            assertEquals(0, SkillSecurityFilter.cleanupExpired());
            assertTrue(recentNames().containsKey("Y"), "ttl 提升后，之前的过期条目不再过期");
        }

        @Test
        @DisplayName("热重载模拟：改 maxSize 后淘汰立即生效")
        void hotReloadMaxSizeChangeTakesEffect() throws Exception {
            when(configManager.getSecurityOfflineCacheTtlMinutes()).thenReturn(120);
            long now = System.currentTimeMillis();
            // 初始 maxSize=5000，大量条目不淘汰
            when(configManager.getSecurityOfflineCacheMaxSize()).thenReturn(5000);
            recentNames().put("A", now - 3000);
            recentNames().put("B", now - 2000);
            recentNames().put("C", now - 1000);
            assertEquals(0, SkillSecurityFilter.cleanupExpired());
            assertEquals(3, recentNames().size());
            // 模拟配置热重载：改为 maxSize=1
            when(configManager.getSecurityOfflineCacheMaxSize()).thenReturn(1);
            SkillSecurityFilter.cleanupExpired();
            assertTrue(recentNames().size() <= 1, "max_size 缩小后立即淘汰多余条目");
        }

        @Test
        @DisplayName("ttl=0 配置：Math.max(1,0) 兜底为 1 分钟，不误清刚加入的条目")
        void ttlZeroClampedToOneMinute() throws Exception {
            when(configManager.getSecurityOfflineCacheTtlMinutes()).thenReturn(0);
            when(configManager.getSecurityOfflineCacheMaxSize()).thenReturn(5000);
            recentNames().put("Fresh", System.currentTimeMillis());
            assertEquals(0, SkillSecurityFilter.cleanupExpired());
            assertTrue(recentNames().containsKey("Fresh"));
        }
    }
}
