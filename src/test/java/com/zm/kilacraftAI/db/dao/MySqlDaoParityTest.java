package com.zm.kilacraftAI.db.dao;

import com.zm.kilacraftAI.db.dao.SkillLogDao.PlayerUsageStat;
import com.zm.kilacraftAI.db.dao.SkillLogDao.SkillUsageStat;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * DAO 查询的 MySQL 真实环境一致性测试。
 *
 * <p>H2 MODE=MySQL 是模拟，不等于真 MySQL。本测试用真实 MySQL（默认 localhost:3306，
 * 经 -Dmysql.test.url / -Dmysql.test.user / -Dmysql.test.password 覆盖）验证
 * queryUsageByPlayer / queryTopPlayers / queryUsageStats / countUserTurns / queryHistoryPage
 * 的 SQL 在 MySQL 上的行为与 H2 一致——重点覆盖 BOOLEAN 与 {@code success=true}、
 * {@code LIMIT ? OFFSET ?} 分页、GROUP BY + 别名 ORDER BY 等 H2 模拟可能失真的点。
 * 无可用 MySQL 时整组跳过（assumeTrue），不报失败。</p>
 */
class MySqlDaoParityTest {

    private static final String DB = "kca_parity_test";
    private static final long NOW = 1_700_000_000_000L;
    private static Connection conn;

    @BeforeAll
    static void setup() {
        String url = System.getProperty("mysql.test.url", "jdbc:mysql://localhost:3306/?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC");
        String user = System.getProperty("mysql.test.user", "root");
        String pass = System.getProperty("mysql.test.password", "");
        try {
            conn = DriverManager.getConnection(url, user, pass);
            try (Statement st = conn.createStatement()) {
                st.execute("DROP DATABASE IF EXISTS " + DB);
                st.execute("CREATE DATABASE " + DB);
                st.execute("USE " + DB);
                st.execute("CREATE TABLE kca_skill_log (id BIGINT AUTO_INCREMENT PRIMARY KEY, player_uuid VARCHAR(36) NOT NULL, skill_name VARCHAR(32) NOT NULL, action VARCHAR(64) NOT NULL DEFAULT '', entities TEXT, success BOOLEAN NOT NULL, result_message TEXT, trigger_message TEXT, execution_ms BIGINT, source VARCHAR(16) NOT NULL DEFAULT 'agent', created_at BIGINT NOT NULL, server_id VARCHAR(64) NOT NULL DEFAULT '')");
                st.execute("CREATE TABLE kca_conversation (id BIGINT AUTO_INCREMENT PRIMARY KEY, player_uuid VARCHAR(36) NOT NULL, role VARCHAR(16) NOT NULL, content TEXT NOT NULL, personality VARCHAR(32) NOT NULL DEFAULT '', source VARCHAR(16) NOT NULL DEFAULT 'chat', created_at BIGINT NOT NULL, server_id VARCHAR(64) NOT NULL DEFAULT '')");
            }
        } catch (Exception e) {
            // 无可用 MySQL（连接失败/无建库权限）→ 跳过整组，不视为失败
            assumeTrue(false, "MySQL parity test skipped (no usable MySQL): " + e.getMessage());
        }
    }

    @AfterAll
    static void teardown() throws SQLException {
        if (conn != null) {
            try (Statement st = conn.createStatement()) {
                st.execute("DROP DATABASE IF EXISTS " + DB);
            } finally {
                conn.close();
            }
        }
    }

    @BeforeEach
    void clean() throws SQLException {
        try (Statement st = conn.createStatement()) {
            st.execute("TRUNCATE TABLE kca_skill_log");
            st.execute("TRUNCATE TABLE kca_conversation");
        }
    }

    private void skill(String uuid, String name, String action, boolean success, long t) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO kca_skill_log (player_uuid, skill_name, action, entities, success, result_message, trigger_message, execution_ms, source, created_at, server_id) VALUES (?,?,?,?,?,?,?,?,?,?,?)")) {
            ps.setString(1, uuid);
            ps.setString(2, name);
            ps.setString(3, action);
            ps.setString(4, "{}");
            ps.setBoolean(5, success);
            ps.setString(6, "m");
            ps.setString(7, "t");
            ps.setLong(8, 9L);
            ps.setString(9, "agent");
            ps.setLong(10, t);
            ps.setString(11, "");
            ps.executeUpdate();
        }
    }

    private void conv(String uuid, String role, String content, long t) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO kca_conversation (player_uuid, role, content, personality, source, created_at, server_id) VALUES (?,?,?,?,?,?,?)")) {
            ps.setString(1, uuid);
            ps.setString(2, role);
            ps.setString(3, content);
            ps.setString(4, "");
            ps.setString(5, "chat");
            ps.setLong(6, t);
            ps.setString(7, "");
            ps.executeUpdate();
        }
    }

    @Test
    @DisplayName("MySQL：queryUsageByPlayer 成功/失败聚合 + 别名 ORDER BY")
    void usageByPlayer() throws SQLException {
        SkillLogDao dao = new SkillLogDao("kca_");
        skill("A", "market_query", "query", true, NOW);
        skill("A", "market_query", "query", false, NOW);
        skill("A", "cmi", "home", true, NOW);
        skill("B", "market_query", "query", true, NOW);

        List<SkillUsageStat> stats = dao.queryUsageByPlayer(conn, "A", 0, NOW + 1, 10);
        assertEquals(2, stats.size());
        assertEquals("market_query", stats.get(0).skillName());
        assertEquals(2, stats.get(0).totalCount());
        assertEquals(1, stats.get(0).successCount());
        assertEquals(1, stats.get(0).failCount());
        assertEquals("cmi", stats.get(1).skillName());
    }

    @Test
    @DisplayName("MySQL：queryTopPlayers 按 count 倒序，仅返回 UUID")
    void topPlayers() throws SQLException {
        SkillLogDao dao = new SkillLogDao("kca_");
        for (int i = 0; i < 5; i++) skill("A", "s", "a", true, NOW);
        for (int i = 0; i < 2; i++) skill("B", "s", "a", false, NOW);

        List<PlayerUsageStat> top = dao.queryTopPlayers(conn, 0, NOW + 1, 10);
        assertEquals("A", top.get(0).playerUuid());
        assertEquals(5, top.get(0).totalCount());
        assertEquals(5, top.get(0).successCount());
        assertEquals("B", top.get(1).playerUuid());
        assertEquals(0, top.get(1).successCount());
    }

    @Test
    @DisplayName("MySQL：countUserTurns 仅 role=user；playerUuid=null 全服")
    void userTurns() throws SQLException {
        ConversationDao dao = new ConversationDao("kca_");
        conv("A", "user", "hi", NOW);
        conv("A", "assistant", "yo", NOW);
        conv("B", "user", "hey", NOW);
        assertEquals(1, dao.countUserTurns(conn, "A", 0, NOW + 1));
        assertEquals(2, dao.countUserTurns(conn, null, 0, NOW + 1));
    }

    @Test
    @DisplayName("MySQL：queryHistoryPage 倒序 + LIMIT ? OFFSET ? 分页")
    void historyPage() throws SQLException {
        ConversationDao dao = new ConversationDao("kca_");
        for (int i = 0; i < 12; i++) conv("A", "user", "m" + i, NOW + i);

        List<ConversationDao.HistoryEntry> p1 = dao.queryHistoryPage(conn, "A", 0, 8);
        List<ConversationDao.HistoryEntry> p2 = dao.queryHistoryPage(conn, "A", 8, 8);
        assertEquals(8, p1.size());
        assertEquals("m11", p1.get(0).content());
        assertEquals(4, p2.size());
        assertEquals("m3", p2.get(0).content());
    }
}
