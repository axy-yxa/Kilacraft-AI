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

import static org.junit.jupiter.api.Assertions.*;

/**
 * ConversationDao.loadOlder 单元测试——历史无限加载的时间窗口查询。
 *
 * <p>真实 H2 + MODE=MySQL，建表含 trace 列（与 SchemaManager v3 对齐）。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-10
 */
class ConversationDaoLoadOlderTest {

    private static Connection conn;
    private ConversationDao dao;

    @BeforeAll
    static void setup() throws SQLException {
        conn = DriverManager.getConnection("jdbc:h2:mem:older;MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        try (Statement st = conn.createStatement()) {
            st.execute("CREATE TABLE kca_conversation (id BIGINT AUTO_INCREMENT PRIMARY KEY, player_uuid VARCHAR(36) NOT NULL, role VARCHAR(16) NOT NULL, content TEXT NOT NULL, personality VARCHAR(32) NOT NULL DEFAULT '', source VARCHAR(16) NOT NULL DEFAULT 'chat', created_at BIGINT NOT NULL, server_id VARCHAR(64) NOT NULL DEFAULT '', trace TEXT, elapsed_ms BIGINT NOT NULL DEFAULT 0)");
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

    private void insert(String uuid, String role, String content, long createdAt, String source, String trace) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO kca_conversation (player_uuid, role, content, personality, source, created_at, server_id, trace) VALUES (?,?,?,?,?,?,?,?)")) {
            ps.setString(1, uuid);
            ps.setString(2, role);
            ps.setString(3, content);
            ps.setString(4, "");
            ps.setString(5, source);
            ps.setLong(6, createdAt);
            ps.setString(7, "");
            ps.setString(8, trace);
            ps.executeUpdate();
        }
    }

    @Test
    @DisplayName("loadOlder：只查 beforeTimestamp 之前的消息（时间正序）")
    void loadsOnlyOlder() throws Exception {
        insert("u1", "user", "old1", 1000, "chat", null);
        insert("u1", "assistant", "old2", 2000, "chat", "思考1");
        insert("u1", "user", "recent", 5000, "chat", null);

        Deque<ConversationManager.Message> older = dao.loadOlder(conn, "u1", "", "'chat'", 3000, 10);
        assertEquals(2, older.size(), "beforeTimestamp=3000 应只返回 1000/2000 两条");
        assertEquals("old1", older.getFirst().content);
        assertEquals("old2", older.getLast().content);
    }

    @Test
    @DisplayName("loadOlder：时间正序（最旧在前）")
    void ascendingOrder() throws Exception {
        insert("u1", "user", "m1", 1000, "chat", null);
        insert("u1", "assistant", "m2", 2000, "chat", null);
        insert("u1", "assistant", "m3", 3000, "chat", null);

        Deque<ConversationManager.Message> older = dao.loadOlder(conn, "u1", "", "'chat'", 9999, 10);
        assertEquals("m1", older.getFirst().content);
        assertEquals("m3", older.getLast().content);
    }

    @Test
    @DisplayName("loadOlder：limit 生效（返回最近 N 条更早消息）")
    void limitApplies() throws Exception {
        for (int i = 0; i < 10; i++) {
            insert("u1", "user", "msg" + i, 1000L + i * 100, "chat", null);
        }
        Deque<ConversationManager.Message> older = dao.loadOlder(conn, "u1", "", "'chat'", 9999, 3);
        assertEquals(3, older.size());
        // 返回最近 3 条（时间正序）：msg7/msg8/msg9
        assertEquals("msg7", older.getFirst().content);
        assertEquals("msg9", older.getLast().content);
    }

    @Test
    @DisplayName("loadOlder：source 过滤生效")
    void sourceFilter() throws Exception {
        insert("u1", "user", "chatMsg", 1000, "chat", null);
        insert("u1", "user", "commandMsg", 2000, "command", null);
        insert("u1", "user", "modMsg", 3000, "mod", null);

        Deque<ConversationManager.Message> older = dao.loadOlder(conn, "u1", "", "'chat','command','mod'", 9999, 10);
        assertEquals(3, older.size());
        Deque<ConversationManager.Message> onlyChat = dao.loadOlder(conn, "u1", "", "'chat'", 9999, 10);
        assertEquals(1, onlyChat.size());
        assertEquals("chatMsg", onlyChat.getFirst().content);
    }

    @Test
    @DisplayName("loadOlder：trace 列随消息返回")
    void traceLoaded() throws Exception {
        insert("u1", "assistant", "thinking reply", 2000, "chat", "我的思考过程");
        Deque<ConversationManager.Message> older = dao.loadOlder(conn, "u1", "", "'chat'", 9999, 10);
        assertEquals(1, older.size());
        assertEquals("我的思考过程", older.getFirst().trace);
    }

    @Test
    @DisplayName("loadOlder：无更早消息返回空")
    void emptyWhenNoOlder() throws Exception {
        insert("u1", "user", "only", 5000, "chat", null);
        Deque<ConversationManager.Message> older = dao.loadOlder(conn, "u1", "", "'chat'", 1000, 10);
        assertTrue(older.isEmpty());
    }

    @Test
    @DisplayName("loadOlder：玩家隔离（只查指定玩家）")
    void playerIsolation() throws Exception {
        insert("u1", "user", "mine", 1000, "chat", null);
        insert("u2", "user", "theirs", 1000, "chat", null);
        Deque<ConversationManager.Message> older = dao.loadOlder(conn, "u1", "", "'chat'", 9999, 10);
        assertEquals(1, older.size());
        assertEquals("mine", older.getFirst().content);
    }
}
