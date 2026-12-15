package com.zm.kilacraftAI.db.dao;

import com.zm.kilacraftAI.service.conversation.ConversationManager;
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
import java.util.Deque;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ConversationDao 会话维度查询测试（真实 H2 + MODE=MySQL）。
 *
 * <p>覆盖会话切换/恢复的 loadBySession、Mod 上翻 loadOlderBySession、
 * session show 的 querySessionPage/countBySession、batchInsert 的 session_id 列。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-23
 */
class ConversationDaoSessionTest {

    private static Connection conn;
    private ConversationDao dao;

    @BeforeAll
    static void setup() throws SQLException {
        conn = DriverManager.getConnection("jdbc:h2:mem:convsession;MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        try (Statement st = conn.createStatement()) {
            st.execute("CREATE TABLE kca_conversation (id BIGINT AUTO_INCREMENT PRIMARY KEY, player_uuid VARCHAR(36) NOT NULL, role VARCHAR(16) NOT NULL, content TEXT NOT NULL, personality VARCHAR(32) NOT NULL DEFAULT '', source VARCHAR(16) NOT NULL DEFAULT 'chat', created_at BIGINT NOT NULL, server_id VARCHAR(64) NOT NULL DEFAULT '', trace TEXT, elapsed_ms BIGINT NOT NULL DEFAULT 0, session_id BIGINT NOT NULL DEFAULT 0)");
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

    private void insert(long sessionId, String role, String content, long createdAt, String trace, long elapsedMs) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO kca_conversation (player_uuid, role, content, personality, source, created_at, server_id, trace, elapsed_ms, session_id) VALUES ('u1', ?, ?, '', 'chat', ?, '', ?, ?, ?)")) {
            ps.setString(1, role);
            ps.setString(2, content);
            ps.setLong(3, createdAt);
            ps.setString(4, trace);
            ps.setLong(5, elapsedMs);
            ps.setLong(6, sessionId);
            ps.executeUpdate();
        }
    }

    @Test
    @DisplayName("loadBySession：取最近 N 条并反转为时间正序，trace/elapsed 随行")
    void loadBySessionRecentAscending() throws SQLException {
        for (int i = 1; i <= 5; i++) {
            insert(11, "user", "m" + i, 1000L * i, null, 0);
            insert(11, "assistant", "r" + i, 1000L * i + 1, i == 5 ? "{\"stages\":[]}" : null, i == 5 ? 42L : 0);
        }
        insert(22, "user", "别的会话", 1500, null, 0);

        Deque<ConversationManager.Message> loaded = dao.loadBySession(conn, 11, 4);
        assertEquals(4, loaded.size(), "limit 生效");
        assertEquals("m4", loaded.peekFirst().content, "取最近 4 条的最早一条");
        assertEquals("r5", loaded.peekLast().content, "最新在尾部");
        ConversationManager.Message last = loaded.peekLast();
        assertEquals("{\"stages\":[]}", last.trace);
        assertEquals(42L, last.elapsedMs);
    }

    @Test
    @DisplayName("loadOlderBySession：会话内上翻，不跨会话")
    void loadOlderWithinSession() throws SQLException {
        for (int i = 1; i <= 5; i++) {
            insert(11, "user", "m" + i, 1000L * i, null, 0);
        }
        insert(22, "user", "别的会话更早", 100, null, 0);

        Deque<ConversationManager.Message> older = dao.loadOlderBySession(conn, 11, 3000, 10);
        assertEquals(2, older.size(), "只含 created_at < 3000 的本会话消息");
        assertEquals("m1", older.peekFirst().content);
        assertEquals("m2", older.peekLast().content);
    }

    @Test
    @DisplayName("querySessionPage/countBySession：倒序分页（session show 用）")
    void sessionPageAndCount() throws SQLException {
        for (int i = 1; i <= 5; i++) {
            insert(11, "user", "m" + i, 1000L * i, null, 0);
        }
        insert(22, "user", "x", 999, null, 0);

        assertEquals(5, dao.countBySession(conn, 11));
        List<ConversationDao.HistoryEntry> page = dao.querySessionPage(conn, 11, 0, 3);
        assertEquals(3, page.size());
        assertEquals("m5", page.get(0).content(), "倒序：最新在前");
        assertEquals("m3", page.get(2).content());
        assertEquals(2, dao.querySessionPage(conn, 11, 3, 3).size());
    }

    @Test
    @DisplayName("batchInsert：session_id 列写入，短数组默认 0")
    void batchInsertWithSessionId() throws SQLException {
        java.util.List<String[]> rows = new java.util.ArrayList<>();
        // 8 元素（无 session_id 段）→ 默认 0
        rows.add(new String[]{"u1", "user", "旁路消息", "", "chat", "1000", null, "0"});
        // 9 元素（含 session_id）
        rows.add(new String[]{"u1", "user", "会话消息", "", "chat", "2000", null, "0", "77"});
        dao.batchInsert(conn, rows, "srv");

        try (Statement st = conn.createStatement();
             java.sql.ResultSet rs = st.executeQuery("SELECT content, session_id FROM kca_conversation ORDER BY created_at")) {
            assertTrue(rs.next());
            assertEquals("旁路消息", rs.getString(1));
            assertEquals(0L, rs.getLong(2));
            assertTrue(rs.next());
            assertEquals("会话消息", rs.getString(1));
            assertEquals(77L, rs.getLong(2));
        }
    }
}
