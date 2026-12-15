package com.zm.kilacraftAI.db;

import com.zm.kilacraftAI.common.enums.DatabaseTypeEnum;
import com.zm.kilacraftAI.db.model.DatabaseConfig;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.*;

/**
 * SchemaManager migrateV3 会话改造测试：session_id 列、conversation_session 表、旧数据回填。
 *
 * <p>真实 H2 + MODE=MySQL，反射调 migrateV3（与 SchemaManagerMigrateV3Test 同模式）。
 * 回填范围红线：greeting 与 PLUGIN 人格行留在 session_id=0 旁路桶。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-23
 */
class SchemaManagerSessionBackfillTest {

    private static Connection conn;

    @BeforeAll
    static void setup() throws Exception {
        conn = DriverManager.getConnection("jdbc:h2:mem:sessionbackfill;MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        try (Statement st = conn.createStatement()) {
            st.execute("CREATE TABLE kca_conversation (id BIGINT AUTO_INCREMENT PRIMARY KEY, player_uuid VARCHAR(36) NOT NULL, role VARCHAR(16) NOT NULL, content TEXT NOT NULL, personality VARCHAR(32) NOT NULL DEFAULT '', source VARCHAR(16) NOT NULL DEFAULT 'chat', created_at BIGINT NOT NULL, server_id VARCHAR(64) NOT NULL DEFAULT '')");
            // migrateV3 会先给 skill_log 加 round 列，表必须存在
            st.execute("CREATE TABLE kca_skill_log (id BIGINT AUTO_INCREMENT PRIMARY KEY, player_uuid VARCHAR(36) NOT NULL, skill_name VARCHAR(32) NOT NULL, action VARCHAR(64) NOT NULL DEFAULT '', entities TEXT, success BOOLEAN NOT NULL, result_message TEXT, trigger_message TEXT, execution_ms BIGINT, source VARCHAR(16) NOT NULL DEFAULT 'agent', created_at BIGINT NOT NULL, server_id VARCHAR(64) NOT NULL DEFAULT '')");
            insert("a-uuid", "user", "帮我看下服务器状态", "", "chat", 1000);
            insert("a-uuid", "assistant", "服务器一切正常", "", "chat", 1100);
            insert("a-uuid", "user", "再查一下在线人数", "", "command", 2000);
            // greeting 行：孤立 assistant，必须留在 session_id=0
            insert("a-uuid", "assistant", "欢迎回来！", "", "greeting", 900);
            // PLUGIN 人格行：独立池，必须留在 session_id=0
            insert("b-uuid", "user", "人格对话", "maid", "plugin", 1500);
        }
    }

    @AfterAll
    static void teardown() throws SQLException {
        conn.close();
    }

    private static void insert(String uuid, String role, String content, String personality, String source, long createdAt) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO kca_conversation (player_uuid, role, content, personality, source, created_at, server_id) VALUES (?,?,?,?,?,?,?)")) {
            ps.setString(1, uuid);
            ps.setString(2, role);
            ps.setString(3, content);
            ps.setString(4, personality);
            ps.setString(5, source);
            ps.setLong(6, createdAt);
            ps.setString(7, "");
            ps.executeUpdate();
        }
    }

    private void invokeMigrateV3() throws Exception {
        SchemaManager manager = new SchemaManager(new TestProvider(), "kca_", DatabaseTypeEnum.H2);
        java.lang.reflect.Method m = SchemaManager.class.getDeclaredMethod("migrateV3", Connection.class);
        m.setAccessible(true);
        m.invoke(manager, conn);
    }

    @Test
    @DisplayName("migrateV3：加 session_id 列 + 建会话表 + 回填正确归属")
    void backfillGroupsLegacyRows() throws Exception {
        invokeMigrateV3();

        // 会话表：只有玩家 A 一个遗留会话（B 只有人格行、greeting 不算）
        long sessionId;
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT id, player_uuid, title, created_at, last_message_at FROM kca_conversation_session")) {
            assertTrue(rs.next(), "应建出一个遗留会话");
            sessionId = rs.getLong("id");
            assertEquals("a-uuid", rs.getString("player_uuid"));
            assertEquals("帮我看下服务器状态", rs.getString("title"), "标题=最早一条消息");
            assertEquals(1000L, rs.getLong("created_at"));
            assertEquals(2000L, rs.getLong("last_message_at"));
            assertFalse(rs.next(), "不应有第二个会话");
        }

        // A 的 3 条 chat/command 行归入会话
        try (PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM kca_conversation WHERE player_uuid='a-uuid' AND source IN ('chat','command') AND session_id = ?")) {
            ps.setLong(1, sessionId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                assertEquals(3, rs.getInt(1), "A 的对话流消息应全部归入遗留会话");
            }
        }

        // greeting 行与人格行留在 session_id=0
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM kca_conversation WHERE session_id = 0")) {
            rs.next();
            assertEquals(2, rs.getInt(1), "greeting 行 + 人格行应留在旁路桶");
        }
    }

    @Test
    @DisplayName("migrateV3：回填幂等（二次执行不建新会话）")
    void backfillIdempotent() throws Exception {
        invokeMigrateV3();
        invokeMigrateV3();
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM kca_conversation_session")) {
            rs.next();
            assertEquals(1, rs.getInt(1), "重复迁移不应建出新会话");
        }
    }

    /**
     * 最小 DatabaseProvider 桩（migrateV3 直接传 conn，不触 provider）。
     */
    private static class TestProvider implements DatabaseProvider {
        @Override
        public void initialize(DatabaseConfig config) {
        }

        @Override
        public void shutdown() {
        }

        @Override
        public Connection getConnection() {
            return conn;
        }

        @Override
        public boolean testConnection() {
            return true;
        }

        @Override
        public DatabaseTypeEnum getType() {
            return DatabaseTypeEnum.H2;
        }
    }
}
