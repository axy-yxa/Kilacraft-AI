package com.zm.kilacraftAI.command;

import com.zm.kilacraftAI.common.enums.PluginPermissionEnum;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * {@link QueryTarget} 双维度目标解析测试（/kila usage/history/memory 共用）。
 *
 * <p>从用户输入角度覆盖：玩家查自己、控制台缺参、全服聚合、命名玩家在线/离线、
 * 权限拒绝、all 同义词、离线玩家 UUID 反查（含大小写不敏感）。</p>
 */
class QueryTargetTest {

    private Player player(String name, UUID uuid) {
        Player p = mock(Player.class);
        when(p.getName()).thenReturn(name);
        when(p.getUniqueId()).thenReturn(uuid);
        return p;
    }

    // ========== self 路径 ==========

    @Test
    @DisplayName("玩家无参 + 有 query.self → 解析为自己")
    void selfPlayer() {
        UUID id = UUID.randomUUID();
        Player p = player("Steve", id);
        when(p.hasPermission("kilacraft.query.self")).thenReturn(true);

        QueryTarget.Resolved r = QueryTarget.resolve(p, null, PluginPermissionEnum.QUERY_SELF, PluginPermissionEnum.USAGE_OTHER, true);
        assertNotNull(r);
        assertFalse(r.global());
        assertEquals(id, r.uuid());
        assertEquals("Steve", r.displayName());
    }

    @Test
    @DisplayName("玩家无参 + 无 query.self → null（已发送拒绝提示）")
    void selfPlayerNoPerm() {
        Player p = player("Steve", UUID.randomUUID());
        when(p.hasPermission("kilacraft.query.self")).thenReturn(false);
        assertNull(QueryTarget.resolve(p, null, PluginPermissionEnum.QUERY_SELF, PluginPermissionEnum.USAGE_OTHER, true));
    }

    @Test
    @DisplayName("控制台无参 → null（控制台无「自己」）")
    void consoleNoArg() {
        CommandSender console = mock(CommandSender.class);
        assertNull(QueryTarget.resolve(console, null, PluginPermissionEnum.QUERY_SELF, PluginPermissionEnum.USAGE_OTHER, true));
    }

    // ========== all 关键字 ==========

    @Test
    @DisplayName("all + 有 other 权限 + allowAll → 全服聚合")
    void allKeyword() {
        CommandSender sender = mock(CommandSender.class);
        when(sender.hasPermission("kilacraft.usage.other")).thenReturn(true);
        QueryTarget.Resolved r = QueryTarget.resolve(sender, "all", PluginPermissionEnum.QUERY_SELF, PluginPermissionEnum.USAGE_OTHER, true);
        assertNotNull(r);
        assertTrue(r.global());
        assertNull(r.uuid());
    }

    @Test
    @DisplayName("all + 无 other 权限 → null")
    void allKeywordNoPerm() {
        CommandSender sender = mock(CommandSender.class);
        when(sender.hasPermission("kilacraft.usage.other")).thenReturn(false);
        assertNull(QueryTarget.resolve(sender, "all", PluginPermissionEnum.QUERY_SELF, PluginPermissionEnum.USAGE_OTHER, true));
    }

    @Test
    @DisplayName("all + allowAll=false（history/memory 不支持 all）→ 视为玩家名，离线待反查")
    void allKeywordNotAllowed() {
        CommandSender sender = mock(CommandSender.class);
        when(sender.hasPermission("kilacraft.memory.other")).thenReturn(true);
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getPlayerExact("all")).thenReturn(null);
            QueryTarget.Resolved r = QueryTarget.resolve(sender, "all", PluginPermissionEnum.QUERY_SELF, PluginPermissionEnum.MEMORY_OTHER, false);
            assertNotNull(r);
            assertFalse(r.global());
            assertNull(r.uuid());
            assertEquals("all", r.displayName());
        }
    }

    @Test
    @DisplayName("global / server 也是 all 同义词")
    void globalServerKeywords() {
        CommandSender sender = mock(CommandSender.class);
        when(sender.hasPermission("kilacraft.usage.other")).thenReturn(true);
        assertNotNull(QueryTarget.resolve(sender, "global", PluginPermissionEnum.QUERY_SELF, PluginPermissionEnum.USAGE_OTHER, true));
        assertNotNull(QueryTarget.resolve(sender, "server", PluginPermissionEnum.QUERY_SELF, PluginPermissionEnum.USAGE_OTHER, true));
    }

    // ========== 命名玩家 ==========

    @Test
    @DisplayName("命名玩家在线 + 有 other 权限 → 在线 UUID（同步可得）")
    void namedOnline() {
        CommandSender sender = mock(CommandSender.class);
        when(sender.hasPermission("kilacraft.memory.other")).thenReturn(true);
        UUID id = UUID.randomUUID();
        Player online = player("Alex", id);
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getPlayerExact("Alex")).thenReturn(online);
            QueryTarget.Resolved r = QueryTarget.resolve(sender, "Alex", PluginPermissionEnum.QUERY_SELF, PluginPermissionEnum.MEMORY_OTHER, false);
            assertNotNull(r);
            assertFalse(r.global());
            assertEquals(id, r.uuid());
            assertEquals("Alex", r.displayName());
        }
    }

    @Test
    @DisplayName("命名玩家离线 + 有 other 权限 → uuid 为空，待异步反查")
    void namedOffline() {
        CommandSender sender = mock(CommandSender.class);
        when(sender.hasPermission("kilacraft.memory.other")).thenReturn(true);
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getPlayerExact("Ghost")).thenReturn(null);
            QueryTarget.Resolved r = QueryTarget.resolve(sender, "Ghost", PluginPermissionEnum.QUERY_SELF, PluginPermissionEnum.MEMORY_OTHER, false);
            assertNotNull(r);
            assertFalse(r.global());
            assertNull(r.uuid());
            assertEquals("Ghost", r.displayName());
        }
    }

    @Test
    @DisplayName("命名玩家 + 无 other 权限 → null")
    void namedNoPerm() {
        CommandSender sender = mock(CommandSender.class);
        when(sender.hasPermission("kilacraft.memory.other")).thenReturn(false);
        assertNull(QueryTarget.resolve(sender, "Alex", PluginPermissionEnum.QUERY_SELF, PluginPermissionEnum.MEMORY_OTHER, false));
    }

    // ========== resolveOfflineUuid（H2） ==========

    private static Connection conn;
    private static final UUID PROFILE_UUID = UUID.fromString("11111111-1111-1111-1111-111111111111");

    @BeforeAll
    static void dbSetup() throws SQLException {
        conn = DriverManager.getConnection("jdbc:h2:mem:qt;MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        try (Statement st = conn.createStatement()) {
            st.execute("CREATE TABLE kca_player_profile (uuid VARCHAR(36) PRIMARY KEY, name VARCHAR(16), first_login BIGINT NOT NULL DEFAULT 0, last_login BIGINT NOT NULL DEFAULT 0, last_logout BIGINT NOT NULL DEFAULT 0, login_count INT NOT NULL DEFAULT 0, total_playtime_ms BIGINT NOT NULL DEFAULT 0, last_world VARCHAR(64) DEFAULT '', last_x DOUBLE DEFAULT 0, last_y DOUBLE DEFAULT 0, last_z DOUBLE DEFAULT 0, last_greeting_time BIGINT NOT NULL DEFAULT 0, profile_data TEXT, profile_analyzed_at BIGINT NOT NULL DEFAULT 0, updated_at BIGINT NOT NULL DEFAULT 0)");
            st.execute("INSERT INTO kca_player_profile (uuid, name) VALUES ('" + PROFILE_UUID + "', 'KnownUser')");
        }
    }

    @AfterAll
    static void dbTeardown() throws SQLException {
        conn.close();
    }

    @Test
    @DisplayName("resolveOfflineUuid：存在画像 → 返回 UUID")
    void resolveOfflineUuid_found() {
        assertEquals(PROFILE_UUID, QueryTarget.resolveOfflineUuid(conn, "kca_", "KnownUser"));
    }

    @Test
    @DisplayName("resolveOfflineUuid：不存在 → null")
    void resolveOfflineUuid_notFound() {
        assertNull(QueryTarget.resolveOfflineUuid(conn, "kca_", "Nobody"));
    }

    @Test
    @DisplayName("resolveOfflineUuid：大小写不敏感（loadByName 用 LOWER）")
    void resolveOfflineUuid_caseInsensitive() {
        assertEquals(PROFILE_UUID, QueryTarget.resolveOfflineUuid(conn, "kca_", "knownuser"));
    }
}
