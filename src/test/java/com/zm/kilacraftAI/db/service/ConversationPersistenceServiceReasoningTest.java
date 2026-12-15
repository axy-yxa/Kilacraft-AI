package com.zm.kilacraftAI.db.service;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.enums.ConversationSourceEnum;
import com.zm.kilacraftAI.config.ConfigManager;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentLinkedQueue;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * ConversationPersistenceService submit 6 参测试——trace 随消息持久化到 DB。
 *
 * <p>真实 H2 验证 writeBatch 的 8 列映射（uuid/role/content/personality/source/createdAt/trace）。
 * 通过反射注入队列与 DAO 依赖，绕过 Bukkit 运行时。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-10
 */
class ConversationPersistenceServiceReasoningTest {

    private static Connection conn;
    private KilacraftAI plugin;
    private ConfigManager configManager;
    private ConversationPersistenceService service;
    private MockedStatic<KilacraftAI> staticMock;

    @BeforeAll
    static void setup() throws SQLException {
        conn = DriverManager.getConnection("jdbc:h2:mem:persist;MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        try (Statement st = conn.createStatement()) {
            st.execute("CREATE TABLE kca_conversation (id BIGINT AUTO_INCREMENT PRIMARY KEY, player_uuid VARCHAR(36) NOT NULL, role VARCHAR(16) NOT NULL, content TEXT NOT NULL, personality VARCHAR(32) NOT NULL DEFAULT '', source VARCHAR(16) NOT NULL DEFAULT 'chat', created_at BIGINT NOT NULL, server_id VARCHAR(64) NOT NULL DEFAULT '', trace TEXT, elapsed_ms BIGINT NOT NULL DEFAULT 0, session_id BIGINT NOT NULL DEFAULT 0)");
        }
    }

    @AfterAll
    static void teardown() throws SQLException {
        conn.close();
    }

    @BeforeEach
    void setUp() throws Exception {
        staticMock = Mockito.mockStatic(KilacraftAI.class);
        plugin = mock(KilacraftAI.class);
        when(KilacraftAI.getInstance()).thenReturn(plugin);
        configManager = mock(ConfigManager.class);
        when(plugin.getConfigManager()).thenReturn(configManager);
        when(plugin.getLogger()).thenReturn(java.util.logging.Logger.getGlobal());

        com.zm.kilacraftAI.db.DatabaseManager dbManager = mock(com.zm.kilacraftAI.db.DatabaseManager.class);
        // writeBatch 的 try-with-resources 会关闭连接——每次返回新连接（DB_CLOSE_DELAY=-1 保持内存库存活）
        when(dbManager.getConnection()).thenAnswer(inv -> DriverManager.getConnection("jdbc:h2:mem:persist;MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", ""));
        when(dbManager.getTablePrefix()).thenReturn("kca_");
        service = new ConversationPersistenceService(plugin, dbManager,
                mock(com.zm.kilacraftAI.service.conversation.ConversationManager.class), 10, 30, false, "test-server");
        // 清空队列（用新连接，static conn 可能已被上一个测试的 try-with-resources 关闭）
        try (Connection c = DriverManager.getConnection("jdbc:h2:mem:persist;MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
             Statement st = c.createStatement()) {
            st.execute("DELETE FROM kca_conversation");
        }
        Field q = ConversationPersistenceService.class.getDeclaredField("writeQueue");
        q.setAccessible(true);
        ((java.util.Queue<?>) q.get(service)).clear();
    }

    @AfterEach
    void tearDown() {
        staticMock.close();
    }

    private void flushDirectly() throws Exception {
        // 直接反射调 doFlush（绕过 IO 线程池）
        Method m = ConversationPersistenceService.class.getDeclaredMethod("doFlush");
        m.setAccessible(true);
        m.invoke(service);
    }

    @Test
    @DisplayName("submit：trace 随 assistant 消息写入 DB（8 列映射）")
    void submitWithReasoningPersists() throws Exception {
        UUID pid = UUID.randomUUID();
        service.submit(pid, "user", "玩家消息", "", "chat", null, 0, 0);
        service.submit(pid, "assistant", "AI 回复", "", "chat", "深度思考内容", 0, 0);
        flushDirectly();

        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT role, content, trace FROM kca_conversation ORDER BY id")) {
            assertTrue(rs.next());
            assertEquals("user", rs.getString("role"));
            assertNull(rs.getString("trace"), "user 消息 trace 应为 null");

            assertTrue(rs.next());
            assertEquals("assistant", rs.getString("role"));
            assertEquals("深度思考内容", rs.getString("trace"), "assistant 消息 trace 应写入 DB");
            assertFalse(rs.next(), "只有 2 条消息");
        }
    }

    @Test
    @DisplayName("submit：trace 为 null 正常写入")
    void submitWithoutReasoning() throws Exception {
        UUID pid = UUID.randomUUID();
        service.submit(pid, "user", "消息", "", "chat", null, 0, 0);
        flushDirectly();
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM kca_conversation")) {
            rs.next();
            assertEquals(1, rs.getInt(1));
        }
    }
}
