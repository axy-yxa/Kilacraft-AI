package com.zm.kilacraftAI.db.dao;

import com.zm.kilacraftAI.db.dao.ConversationDao.HistoryEntry;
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
 * ConversationDao 只读查询测试（真实 H2 + MODE=MySQL）。
 *
 * <p>覆盖 /kila history 与 /kila usage 依赖的 countUserTurns / queryHistoryPage，
 * 模拟 role 过滤、全服聚合、时间范围、分页倒序、玩家隔离、空表等场景。</p>
 */
class ConversationDaoTest {

    private static Connection conn;
    private static final long NOW = 1_700_000_000_000L;
    private ConversationDao dao;

    @BeforeAll
    static void setup() throws SQLException {
        conn = DriverManager.getConnection("jdbc:h2:mem:conv;MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        try (Statement st = conn.createStatement()) {
            st.execute("CREATE TABLE kca_conversation (id BIGINT AUTO_INCREMENT PRIMARY KEY, player_uuid VARCHAR(36) NOT NULL, role VARCHAR(16) NOT NULL, content TEXT NOT NULL, personality VARCHAR(32) NOT NULL DEFAULT '', source VARCHAR(16) NOT NULL DEFAULT 'chat', created_at BIGINT NOT NULL, server_id VARCHAR(64) NOT NULL DEFAULT '')");
        }
    }

    @AfterAll
    static void teardown() throws SQLException {
        conn.close();
    }

    @BeforeEach
    void clean() throws SQLException {
        try (Statement st = conn.createStatement()) {
            st.execute("DELETE FROM kca_conversation");
        }
        dao = new ConversationDao("kca_");
    }

    private void insert(String uuid, String role, String content, long createdAt) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO kca_conversation (player_uuid, role, content, personality, source, created_at, server_id) VALUES (?,?,?,?,?,?,?)")) {
            ps.setString(1, uuid);
            ps.setString(2, role);
            ps.setString(3, content);
            ps.setString(4, "");
            ps.setString(5, "chat");
            ps.setLong(6, createdAt);
            ps.setString(7, "");
            ps.executeUpdate();
        }
    }

    // ========== countUserTurns ==========

    @Test
    @DisplayName("countUserTurns：仅统计 role=user 的消息")
    void countUserTurns_onlyUser() throws SQLException {
        insert("A", "user", "hi", NOW);
        insert("A", "assistant", "hello", NOW);
        insert("A", "system", "sys", NOW);
        insert("A", "user", "again", NOW);
        assertEquals(2, dao.countUserTurns(conn, "A", 0, NOW + 1));
    }

    @Test
    @DisplayName("countUserTurns：playerUuid=null 统计全服所有 user 轮")
    void countUserTurns_global() throws SQLException {
        insert("A", "user", "x", NOW);
        insert("B", "user", "y", NOW);
        insert("A", "assistant", "z", NOW);
        assertEquals(2, dao.countUserTurns(conn, null, 0, NOW + 1));
    }

    @Test
    @DisplayName("countUserTurns：空表返回 0")
    void countUserTurns_empty() throws SQLException {
        assertEquals(0, dao.countUserTurns(conn, "A", 0, NOW + 1));
    }

    @Test
    @DisplayName("countUserTurns：时间范围过滤")
    void countUserTurns_timeRange() throws SQLException {
        insert("A", "user", "old", NOW - 10000);
        insert("A", "user", "new", NOW);
        assertEquals(1, dao.countUserTurns(conn, "A", NOW - 100, NOW + 100));
    }

    // ========== queryHistoryPage ==========

    @Test
    @DisplayName("queryHistoryPage：按 created_at 倒序返回")
    void historyPage_descOrder() throws SQLException {
        insert("A", "user", "first", NOW - 100);
        insert("A", "user", "second", NOW);
        insert("A", "assistant", "third", NOW + 100);
        List<HistoryEntry> page = dao.queryHistoryPage(conn, "A", 0, 10);
        assertEquals(3, page.size());
        assertEquals("third", page.get(0).content());
        assertEquals("second", page.get(1).content());
        assertEquals("first", page.get(2).content());
    }

    @Test
    @DisplayName("queryHistoryPage：分页 offset 跳过前页")
    void historyPage_pagination() throws SQLException {
        for (int i = 0; i < 12; i++) insert("A", "user", "m" + i, NOW + i);
        List<HistoryEntry> p1 = dao.queryHistoryPage(conn, "A", 0, 8);
        List<HistoryEntry> p2 = dao.queryHistoryPage(conn, "A", 8, 8);
        assertEquals(8, p1.size());
        assertEquals(4, p2.size());
        assertEquals("m11", p1.get(0).content());
        assertEquals("m3", p2.get(0).content());
    }

    @Test
    @DisplayName("queryHistoryPage：仅返回指定玩家历史（玩家隔离）")
    void historyPage_playerScoped() throws SQLException {
        insert("A", "user", "a1", NOW);
        insert("B", "user", "b1", NOW);
        List<HistoryEntry> page = dao.queryHistoryPage(conn, "A", 0, 10);
        assertEquals(1, page.size());
        assertEquals("a1", page.get(0).content());
    }

    @Test
    @DisplayName("queryHistoryPage：无历史返回空列表")
    void historyPage_empty() throws SQLException {
        assertTrue(dao.queryHistoryPage(conn, "nobody", 0, 10).isEmpty());
    }

    @Test
    @DisplayName("queryHistoryPage：相同时间戳按 id 倒序保持稳定")
    void historyPage_sameTimestampStableById() throws SQLException {
        insert("A", "user", "older-insert", NOW);
        insert("A", "user", "newer-insert", NOW);
        List<HistoryEntry> page = dao.queryHistoryPage(conn, "A", 0, 10);
        assertEquals("newer-insert", page.get(0).content());
    }
}
