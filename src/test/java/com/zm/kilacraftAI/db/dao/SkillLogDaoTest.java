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

/**
 * SkillLogDao 只读聚合查询测试（真实 H2 + MODE=MySQL，验证 H2/MySQL 语法兼容）。
 *
 * <p>覆盖 /kila usage 命令依赖的 queryUsageByPlayer / queryTopPlayers / queryUsageStats，
 * 模拟多玩家、成功失败混杂、时间范围过滤、limit 截断、空表等用户场景。</p>
 */
class SkillLogDaoTest {

    private static Connection conn;
    private static final long NOW = 1_700_000_000_000L;
    private SkillLogDao dao;

    @BeforeAll
    static void setup() throws SQLException {
        conn = DriverManager.getConnection("jdbc:h2:mem:skilllog;MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        try (Statement st = conn.createStatement()) {
            st.execute("CREATE TABLE kca_skill_log (id BIGINT AUTO_INCREMENT PRIMARY KEY, player_uuid VARCHAR(36) NOT NULL, skill_name VARCHAR(32) NOT NULL, action VARCHAR(64) NOT NULL DEFAULT '', entities TEXT, success BOOLEAN NOT NULL, result_message TEXT, trigger_message TEXT, execution_ms BIGINT, source VARCHAR(16) NOT NULL DEFAULT 'agent', created_at BIGINT NOT NULL, server_id VARCHAR(64) NOT NULL DEFAULT '')");
        }
    }

    @AfterAll
    static void teardown() throws SQLException {
        conn.close();
    }

    @BeforeEach
    void clean() throws SQLException {
        try (Statement st = conn.createStatement()) {
            st.execute("DELETE FROM kca_skill_log");
        }
        dao = new SkillLogDao("kca_");
    }

    private void insert(String uuid, String skill, String action, boolean success, long createdAt) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO kca_skill_log (player_uuid, skill_name, action, entities, success, result_message, trigger_message, execution_ms, source, created_at, server_id) VALUES (?,?,?,?,?,?,?,?,?,?,?)")) {
            ps.setString(1, uuid);
            ps.setString(2, skill);
            ps.setString(3, action);
            ps.setString(4, "{}");
            ps.setBoolean(5, success);
            ps.setString(6, "m");
            ps.setString(7, "t");
            ps.setLong(8, 12L);
            ps.setString(9, "agent");
            ps.setLong(10, createdAt);
            ps.setString(11, "");
            ps.executeUpdate();
        }
    }

    // ========== queryUsageByPlayer ==========

    @Test
    @DisplayName("queryUsageByPlayer：按技能/动作分组，统计成功/失败，按次数倒序")
    void usageByPlayer_groupsAndCounts() throws SQLException {
        insert("A", "market_query", "query", true, NOW);
        insert("A", "market_query", "query", true, NOW);
        insert("A", "market_query", "query", false, NOW);
        insert("A", "cmi", "home", true, NOW);
        insert("B", "market_query", "query", true, NOW);

        List<SkillUsageStat> stats = dao.queryUsageByPlayer(conn, "A", 0, NOW + 1, 10);
        assertEquals(2, stats.size());
        SkillUsageStat first = stats.get(0);
        assertEquals("market_query", first.skillName());
        assertEquals("query", first.action());
        assertEquals(3, first.totalCount());
        assertEquals(2, first.successCount());
        assertEquals(1, first.failCount());
        assertEquals("cmi", stats.get(1).skillName());
        assertEquals(1, stats.get(1).totalCount());
    }

    @Test
    @DisplayName("queryUsageByPlayer：无记录返回空列表")
    void usageByPlayer_empty() throws SQLException {
        assertTrue(dao.queryUsageByPlayer(conn, "nobody", 0, NOW + 1, 10).isEmpty());
    }

    @Test
    @DisplayName("queryUsageByPlayer：时间范围排除区间外记录")
    void usageByPlayer_timeRange() throws SQLException {
        insert("A", "s", "a", true, NOW - 10000);
        insert("A", "s", "a", true, NOW);
        List<SkillUsageStat> stats = dao.queryUsageByPlayer(conn, "A", NOW - 100, NOW + 100, 10);
        assertEquals(1, stats.size());
        assertEquals(1, stats.get(0).totalCount());
    }

    @Test
    @DisplayName("queryUsageByPlayer：limit 截断结果")
    void usageByPlayer_limit() throws SQLException {
        for (int i = 0; i < 5; i++) insert("A", "skill" + i, "act", true, NOW);
        assertEquals(2, dao.queryUsageByPlayer(conn, "A", 0, NOW + 1, 2).size());
    }

    // ========== queryTopPlayers ==========

    @Test
    @DisplayName("queryTopPlayers：按调用次数倒序，仅返回 UUID + 计数")
    void topPlayers_orderAndUuidOnly() throws SQLException {
        for (int i = 0; i < 3; i++) insert("B", "s", "a", true, NOW);
        for (int i = 0; i < 5; i++) insert("A", "s", "a", true, NOW);
        insert("C", "s", "a", false, NOW);

        List<PlayerUsageStat> top = dao.queryTopPlayers(conn, 0, NOW + 1, 10);
        assertEquals(3, top.size());
        assertEquals("A", top.get(0).playerUuid());
        assertEquals(5, top.get(0).totalCount());
        assertEquals(5, top.get(0).successCount());
        assertEquals("B", top.get(1).playerUuid());
        assertEquals(3, top.get(1).totalCount());
        assertEquals("C", top.get(2).playerUuid());
        assertEquals(0, top.get(2).successCount());
    }

    @Test
    @DisplayName("queryTopPlayers：空表返回空列表")
    void topPlayers_empty() throws SQLException {
        assertTrue(dao.queryTopPlayers(conn, 0, NOW + 1, 10).isEmpty());
    }

    @Test
    @DisplayName("queryTopPlayers：limit 截断")
    void topPlayers_limit() throws SQLException {
        insert("A", "s", "a", true, NOW);
        insert("B", "s", "a", true, NOW);
        insert("C", "s", "a", true, NOW);
        assertEquals(2, dao.queryTopPlayers(conn, 0, NOW + 1, 2).size());
    }

    @Test
    @DisplayName("queryTopPlayers：时间范围排除旧记录")
    void topPlayers_timeRange() throws SQLException {
        insert("A", "s", "a", true, NOW - 10000);
        insert("B", "s", "a", true, NOW);
        List<PlayerUsageStat> top = dao.queryTopPlayers(conn, NOW - 100, NOW + 100, 10);
        assertEquals(1, top.size());
        assertEquals("B", top.get(0).playerUuid());
    }

    // ========== queryUsageStats（全服，usage global 视图复用）==========

    @Test
    @DisplayName("queryUsageStats：全服按技能/动作分组并倒序")
    void usageStats_global() throws SQLException {
        insert("A", "market_query", "query", true, NOW);
        insert("B", "market_query", "query", false, NOW);
        insert("A", "cmi", "home", true, NOW);
        List<SkillUsageStat> stats = dao.queryUsageStats(conn, 0, NOW + 1, 10);
        assertEquals(2, stats.size());
        assertEquals(2, stats.get(0).totalCount());
        assertEquals(1, stats.get(1).totalCount());
    }
}
