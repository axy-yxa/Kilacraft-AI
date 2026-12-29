package com.zm.kilacraftAI.db.dao;

import com.zm.kilacraftAI.model.event.ServerEvent;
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
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 隔离表读路径的 server_id 范围测试（真实 H2 + MODE=MySQL）。
 *
 * <p>覆盖 conversation / conversation_session / server_event 三张隔离表：server_id 非空时
 * 只返回本服写入的行，为空时不追加任何条件。统计类查询（画像分析、/kila usage）不在范围内。</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-29
 */
class ServerScopeReadTest {

    private static final UUID PLAYER = UUID.randomUUID();
    private static final UUID FRIEND = UUID.randomUUID();
    private static final long NOW = 1_700_000_000_000L;
    private static Connection conn;

    private final ConversationDao conversationDao = new ConversationDao("kca_");
    private final ConversationSessionDao sessionDao = new ConversationSessionDao("kca_");
    private final ServerEventDao eventDao = new ServerEventDao("kca_");

    @BeforeAll
    static void setup() throws SQLException {
        conn = DriverManager.getConnection("jdbc:h2:mem:serverscope;MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        try (Statement st = conn.createStatement()) {
            st.execute("CREATE TABLE kca_conversation (id BIGINT AUTO_INCREMENT PRIMARY KEY, player_uuid VARCHAR(36) NOT NULL, role VARCHAR(16) NOT NULL, content TEXT NOT NULL, personality VARCHAR(32) NOT NULL DEFAULT '', source VARCHAR(16) NOT NULL DEFAULT 'chat', created_at BIGINT NOT NULL, server_id VARCHAR(64) NOT NULL DEFAULT '', trace TEXT NULL, elapsed_ms BIGINT NOT NULL DEFAULT 0, session_id BIGINT NOT NULL DEFAULT 0)");
            st.execute("CREATE TABLE kca_conversation_session (id BIGINT AUTO_INCREMENT PRIMARY KEY, player_uuid VARCHAR(36) NOT NULL, title VARCHAR(64) NOT NULL DEFAULT '', created_at BIGINT NOT NULL, last_message_at BIGINT NOT NULL, server_id VARCHAR(64) NOT NULL DEFAULT '')");
            st.execute("CREATE TABLE kca_server_event (id BIGINT AUTO_INCREMENT PRIMARY KEY, event_type VARCHAR(32) NOT NULL, player_uuid VARCHAR(36), target_uuid VARCHAR(36), data TEXT, created_at BIGINT NOT NULL, server_id VARCHAR(64) DEFAULT '')");
            st.execute("CREATE TABLE kca_player_profile (uuid VARCHAR(36) PRIMARY KEY, name VARCHAR(64))");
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
            st.execute("DELETE FROM kca_server_event");
            st.execute("DELETE FROM kca_player_profile");
        }
    }

    private void insertConversation(UUID player, String content, long createdAt, String serverId) throws SQLException {
        insertConversationRow(player, content, createdAt, serverId, 0L);
    }

    private void insertSessionMessage(long sessionId, String content, long createdAt, String serverId) throws SQLException {
        insertConversationRow(PLAYER, content, createdAt, serverId, sessionId);
    }

    private void insertConversationRow(UUID player, String content, long createdAt, String serverId, long sessionId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO kca_conversation (player_uuid, role, content, personality, source, created_at, server_id, session_id) VALUES (?, 'user', ?, 'strict_teacher', 'command', ?, ?, ?)")) {
            ps.setString(1, player.toString());
            ps.setString(2, content);
            ps.setLong(3, createdAt);
            ps.setString(4, serverId);
            ps.setLong(5, sessionId);
            ps.executeUpdate();
        }
    }

    private long insertSession(UUID player, String title, long createdAt, String serverId) throws SQLException {
        return sessionDao.insert(conn, player.toString(), title, createdAt, createdAt, serverId);
    }

    private void insertEvent(String type, UUID player, long createdAt, String serverId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO kca_server_event (event_type, player_uuid, data, created_at, server_id) VALUES (?, ?, NULL, ?, ?)")) {
            ps.setString(1, type);
            ps.setString(2, player.toString());
            ps.setLong(3, createdAt);
            ps.setString(4, serverId);
            ps.executeUpdate();
        }
    }

    @Test
    @DisplayName("loadHistory：server_id 非空只读本服行，为空读全部")
    void loadHistoryRespectsScope() throws SQLException {
        insertConversation(PLAYER, "survival-1", NOW, "survival");
        insertConversation(PLAYER, "survival-2", NOW + 1, "survival");
        insertConversation(PLAYER, "minigame-1", NOW + 2, "minigame");

        Deque<com.zm.kilacraftAI.service.conversation.ConversationManager.Message> scoped = conversationDao.loadHistory(conn, PLAYER.toString(), "strict_teacher", "'command'", "survival", 10);
        assertEquals(2, scoped.size(), "只读本服写入的行");
        assertEquals("survival-1", scoped.peekFirst().content);
        assertEquals("survival-2", scoped.peekLast().content);

        assertEquals(3, conversationDao.loadHistory(conn, PLAYER.toString(), "strict_teacher", "'command'", "", 10).size(), "server_id 为空时不过滤");
        assertEquals(3, conversationDao.loadHistory(conn, PLAYER.toString(), "strict_teacher", "'command'", null, 10).size(), "null 与空串同义");
    }

    @Test
    @DisplayName("会话列表、计数、归属：非空只认本服会话；为空只校验玩家归属")
    void sessionQueriesRespectScope() throws SQLException {
        long own = insertSession(PLAYER, "本服", NOW, "survival");
        long foreign = insertSession(PLAYER, "别的子服", NOW + 2, "minigame");
        long legacy = insertSession(PLAYER, "单机时代", NOW + 1, "");
        insertSessionMessage(own, "own", NOW, "survival");
        insertSessionMessage(foreign, "foreign", NOW + 2, "minigame");
        insertSessionMessage(legacy, "legacy", NOW + 1, "");

        List<ConversationSessionDao.SessionEntry> scoped = sessionDao.listSessions(conn, PLAYER.toString(), "survival", 0, 30);
        assertEquals(1, scoped.size(), "只列本服创建的会话");
        assertEquals(own, scoped.get(0).id());
        assertEquals(1, sessionDao.countSessions(conn, PLAYER.toString(), "survival"));
        assertTrue(sessionDao.isOwnedBy(conn, own, PLAYER.toString(), "survival"));
        assertFalse(sessionDao.isOwnedBy(conn, foreign, PLAYER.toString(), "survival"), "其他子服的会话按不属于本人处理");
        assertFalse(sessionDao.isOwnedBy(conn, legacy, PLAYER.toString(), "survival"), "未打标记的旧会话同样不属于已配置 server_id 的子服");

        assertEquals(3, sessionDao.listSessions(conn, PLAYER.toString(), "", 0, 30).size(), "server_id 为空时不过滤");
        assertEquals(3, sessionDao.countSessions(conn, PLAYER.toString(), ""));
        assertTrue(sessionDao.isOwnedBy(conn, foreign, PLAYER.toString(), ""), "为空时只校验玩家归属");
        assertFalse(sessionDao.isOwnedBy(conn, foreign, FRIEND.toString(), ""), "他人会话始终拒绝");
    }

    @Test
    @DisplayName("登录问候的事件读取：本人事件、好友动态、好友登录次数都只取本服")
    void greetingEventReadsRespectScope() throws SQLException {
        insertEvent("PLAYER_DEATH", PLAYER, NOW, "survival");
        insertEvent("PLAYER_ADVANCEMENT", PLAYER, NOW + 1, "minigame");
        // 好友动态只含 PLAYER 类事件（登录属于生命周期事件，只进登录次数统计）
        insertEvent("PLAYER_DEATH", FRIEND, NOW, "survival");
        insertEvent("PLAYER_ADVANCEMENT", FRIEND, NOW + 1, "minigame");
        insertEvent("PLAYER_LOGIN", FRIEND, NOW, "survival");
        insertEvent("PLAYER_LOGIN", FRIEND, NOW + 1, "minigame");
        insertEvent("PLAYER_LOGIN", FRIEND, NOW + 2, "minigame");
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO kca_player_profile (uuid, name) VALUES (?, 'friend')")) {
            ps.setString(1, FRIEND.toString());
            ps.executeUpdate();
        }
        List<UUID> friends = List.of(FRIEND);

        assertEquals(1, eventDao.loadEventsAfter(conn, PLAYER, NOW - 1, "survival", 10).size(), "本人事件只取本服");
        assertEquals(1, eventDao.loadEventsBetween(conn, PLAYER, NOW - 1, NOW + 10, "survival", 10).size());
        assertEquals(1, eventDao.loadEventsForPlayers(conn, friends, NOW - 1, "survival", 10).size(), "好友动态只取本服");
        assertEquals(Map.of("friend", 1), eventDao.countFriendLogins(conn, friends, NOW - 1, "survival"), "好友登录次数只数本服");

        assertEquals(2, eventDao.loadEventsAfter(conn, PLAYER, NOW - 1, "", 10).size(), "server_id 为空时不过滤");
        assertEquals(2, eventDao.loadEventsBetween(conn, PLAYER, 0, NOW + 10, "", 10).size(), "afterTime=0 分支同样不受影响");
        assertEquals(2, eventDao.loadEventsForPlayers(conn, friends, NOW - 1, "", 10).size(), "为空时好友动态两条都可见");
        assertEquals(Map.of("friend", 3), eventDao.countFriendLogins(conn, friends, NOW - 1, ""));
        assertTrue(eventDao.loadEventsForPlayers(conn, List.of(), NOW - 1, "survival", 10).isEmpty(), "空好友列表短路");
    }

    @Test
    @DisplayName("返回的事件对象字段完整映射")
    void mappedEventCarriesFields() throws SQLException {
        insertEvent("PLAYER_DEATH", PLAYER, NOW, "survival");
        List<ServerEvent> events = eventDao.loadEventsAfter(conn, PLAYER, NOW - 1, "survival", 10);
        assertEquals(1, events.size());
        assertEquals(PLAYER, events.get(0).getPlayerUuid());
        assertEquals(NOW, events.get(0).getCreatedAt());
    }
}
