package com.zm.kilacraftAI.db.dao;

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
 * ConversationSessionDao 测试（真实 H2 + MODE=MySQL）。
 *
 * <p>覆盖：insert 自增键、listSessions 的 EXISTS 过滤与倒序、isOwnedBy 归属校验、
 * updateLastMessageAt 的 GREATEST 防回退、deleteExpired / deleteEmptyBefore 清理。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-23
 */
class ConversationSessionDaoTest {

    private static Connection conn;
    private ConversationSessionDao dao;

    @BeforeAll
    static void setup() throws SQLException {
        conn = DriverManager.getConnection("jdbc:h2:mem:sessiondao;MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        try (Statement st = conn.createStatement()) {
            st.execute("CREATE TABLE kca_conversation_session (id BIGINT AUTO_INCREMENT PRIMARY KEY, player_uuid VARCHAR(36) NOT NULL, title VARCHAR(64) NOT NULL DEFAULT '', created_at BIGINT NOT NULL, last_message_at BIGINT NOT NULL, server_id VARCHAR(64) NOT NULL DEFAULT '')");
            st.execute("CREATE TABLE kca_conversation (id BIGINT AUTO_INCREMENT PRIMARY KEY, player_uuid VARCHAR(36) NOT NULL, role VARCHAR(16) NOT NULL, content TEXT NOT NULL, personality VARCHAR(32) NOT NULL DEFAULT '', source VARCHAR(16) NOT NULL DEFAULT 'chat', created_at BIGINT NOT NULL, server_id VARCHAR(64) NOT NULL DEFAULT '', session_id BIGINT NOT NULL DEFAULT 0)");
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
            st.execute("DELETE FROM kca_conversation_session");
        }
        dao = new ConversationSessionDao("kca_");
    }

    private void addMessage(long sessionId, long createdAt) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO kca_conversation (player_uuid, role, content, personality, source, created_at, server_id, session_id) VALUES ('u1','user','m','', 'chat', ?, '', ?)")) {
            ps.setLong(1, createdAt);
            ps.setLong(2, sessionId);
            ps.executeUpdate();
        }
    }

    @Test
    @DisplayName("insert：返回自增 id，findById 取回完整字段")
    void insertAndFind() throws SQLException {
        long id = dao.insert(conn, "u1", "第一个会话", 1000, 1000, "");
        assertTrue(id > 0);
        ConversationSessionDao.SessionEntry entry = dao.findById(conn, id);
        assertNotNull(entry);
        assertEquals("第一个会话", entry.title());
        assertEquals(1000L, entry.createdAt());
        assertNull(dao.findById(conn, 99999L), "不存在的会话返回 null");
    }

    @Test
    @DisplayName("listSessions：只含有消息的会话，按最近消息倒序")
    void listSessionsFiltersEmptyAndOrders() throws SQLException {
        long s1 = dao.insert(conn, "u1", "旧会话", 1000, 1000, "");
        long s2 = dao.insert(conn, "u1", "新会话", 2000, 5000, "");
        long empty = dao.insert(conn, "u1", "空会话", 3000, 3000, "");
        long otherPlayer = dao.insert(conn, "u2", "别人的", 100, 900, "");
        addMessage(s1, 1000);
        addMessage(s2, 5000);
        addMessage(otherPlayer, 900);

        List<ConversationSessionDao.SessionEntry> list = dao.listSessions(conn, "u1", "", 0, 30);
        assertEquals(2, list.size(), "空会话与他人会话不应出现");
        assertEquals(s2, list.get(0).id(), "按 last_message_at 倒序");
        assertEquals(s1, list.get(1).id());

        // 分页
        assertEquals(1, dao.listSessions(conn, "u1", "", 1, 1).size());
        assertTrue(dao.listSessions(conn, "u1", "", 2, 1).isEmpty(), "越界页返回空");
    }

    @Test
    @DisplayName("isOwnedBy：归属校验（他人/不存在均为 false）")
    void ownershipCheck() throws SQLException {
        long id = dao.insert(conn, "u1", "会话", 1000, 1000, "");
        assertTrue(dao.isOwnedBy(conn, id, "u1", ""));
        assertFalse(dao.isOwnedBy(conn, id, "u2", ""), "他人会话应拒绝");
        assertFalse(dao.isOwnedBy(conn, 99999L, "u1", ""), "不存在的会话返回 false");
    }

    @Test
    @DisplayName("updateLastMessageAt：GREATEST 防回退")
    void lastMessageAtNeverRegresses() throws SQLException {
        long id = dao.insert(conn, "u1", "会话", 1000, 1000, "");
        dao.updateLastMessageAt(conn, id, 5000);
        dao.updateLastMessageAt(conn, id, 3000);
        assertEquals(5000L, dao.findById(conn, id).lastMessageAt(), "时间戳不应回退");
    }

    @Test
    @DisplayName("deleteExpired：按 last_message_at 清理过期会话")
    void deleteExpiredSessions() throws SQLException {
        long old = dao.insert(conn, "u1", "过期", 100, 100, "");
        long fresh = dao.insert(conn, "u1", "活跃", 5000, 9000, "");
        int deleted = dao.deleteExpired(conn, 1000);
        assertEquals(1, deleted);
        assertNull(dao.findById(conn, old));
        assertNotNull(dao.findById(conn, fresh));
    }

    @Test
    @DisplayName("deleteEmptyBefore：只删超期空会话，有消息的与未超期的保留")
    void deleteEmptySessions() throws SQLException {
        long emptyOld = dao.insert(conn, "u1", "空且超期", 100, 100, "");
        long emptyFresh = dao.insert(conn, "u1", "空但未超期", 5000, 5000, "");
        long withMsg = dao.insert(conn, "u1", "有消息", 100, 100, "");
        addMessage(withMsg, 200);
        int deleted = dao.deleteEmptyBefore(conn, 1000);
        assertEquals(1, deleted);
        assertNull(dao.findById(conn, emptyOld));
        assertNotNull(dao.findById(conn, emptyFresh));
        assertNotNull(dao.findById(conn, withMsg));
    }
}
