package com.zm.kilacraftAI.db;

import com.zm.kilacraftAI.common.enums.DatabaseTypeEnum;
import com.zm.kilacraftAI.db.model.DatabaseConfig;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.*;

/**
 * SchemaManager migrateV3 单元测试——conversation 表加 trace 列（幂等）。
 *
 * <p>真实 H2 + MODE=MySQL。直接反射调 migrateV3（绕开版本表依赖）。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-10
 */
class SchemaManagerMigrateV3Test {

    private static Connection conn;

    @BeforeAll
    static void setup() throws Exception {
        conn = DriverManager.getConnection("jdbc:h2:mem:schema;MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        try (Statement st = conn.createStatement()) {
            // 建一个无 trace 列的旧版 conversation 表（模拟 v2 库）
            st.execute("CREATE TABLE kca_conversation (id BIGINT AUTO_INCREMENT PRIMARY KEY, player_uuid VARCHAR(36) NOT NULL, role VARCHAR(16) NOT NULL, content TEXT NOT NULL, personality VARCHAR(32) NOT NULL DEFAULT '', source VARCHAR(16) NOT NULL DEFAULT 'chat', created_at BIGINT NOT NULL, server_id VARCHAR(64) NOT NULL DEFAULT '')");
            // 建一个无 round 列的旧版 skill_log 表（migrateV3 也给它加 round 列）
            st.execute("CREATE TABLE kca_skill_log (id BIGINT AUTO_INCREMENT PRIMARY KEY, player_uuid VARCHAR(36) NOT NULL, skill_name VARCHAR(32) NOT NULL, action VARCHAR(64) NOT NULL DEFAULT '', entities TEXT, success BOOLEAN NOT NULL, result_message TEXT, trigger_message TEXT, execution_ms BIGINT, source VARCHAR(16) NOT NULL DEFAULT 'agent', created_at BIGINT NOT NULL, server_id VARCHAR(64) NOT NULL DEFAULT '')");
        }
    }

    @AfterAll
    static void teardown() throws SQLException {
        conn.close();
    }

    private boolean hasReasoningColumn() throws SQLException {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_NAME = 'KCA_CONVERSATION' AND COLUMN_NAME = 'TRACE'")) {
            rs.next();
            return rs.getInt(1) > 0;
        }
    }

    private boolean hasElapsedMsColumn() throws SQLException {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_NAME = 'KCA_CONVERSATION' AND COLUMN_NAME = 'ELAPSED_MS'")) {
            rs.next();
            return rs.getInt(1) > 0;
        }
    }

    private SchemaManager newManager(DatabaseTypeEnum type) {
        return new SchemaManager(new TestProvider(), "kca_", type);
    }

    private void invokeMigrateV3(SchemaManager manager) throws Exception {
        java.lang.reflect.Method m = SchemaManager.class.getDeclaredMethod("migrateV3", Connection.class);
        m.setAccessible(true);
        m.invoke(manager, conn);
    }

    @Test
    @DisplayName("migrateV3：旧表加 trace 列")
    void addsReasoningColumn() throws Exception {
        invokeMigrateV3(newManager(DatabaseTypeEnum.H2));
        assertTrue(hasReasoningColumn(), "migrateV3 应加 trace 列");
        assertTrue(hasElapsedMsColumn(), "migrateV3 应加 elapsed_ms 列");
    }

    @Test
    @DisplayName("migrateV3：幂等（已存在时跳过不报错）")
    void idempotent() throws Exception {
        // 第二次调用（列已存在）不应抛异常
        assertDoesNotThrow(() -> invokeMigrateV3(newManager(DatabaseTypeEnum.H2)));
    }

    @Test
    @DisplayName("migrateV3：加列后旧数据可读（trace 为 NULL）")
    void oldDataReadable() throws Exception {
        // 独立确保前置（JUnit 方法顺序不保证；migrateV3 幂等可重复调）
        invokeMigrateV3(newManager(DatabaseTypeEnum.H2));
        try (Statement st = conn.createStatement()) {
            st.execute("INSERT INTO kca_conversation (player_uuid, role, content, personality, source, created_at, server_id) VALUES ('u1', 'user', '旧消息', '', 'chat', 1000, '')");
            try (ResultSet rs = st.executeQuery("SELECT trace FROM kca_conversation WHERE player_uuid = 'u1'")) {
                assertTrue(rs.next());
                assertNull(rs.getString("trace"), "旧数据的 trace 应为 NULL");
            }
        }
    }

    /**
     * 最小 DatabaseProvider 桩（SchemaManager 构造只需要 provider 引用，migrateV3 直接传 conn）。
     */
    private static class TestProvider implements DatabaseProvider {
        @Override
        public void initialize(DatabaseConfig config) throws SQLException {
        }

        @Override
        public void shutdown() {
        }

        @Override
        public Connection getConnection() throws SQLException {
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
