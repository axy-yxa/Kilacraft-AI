package com.zm.kilacraftAI.command;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.command.impl.UsageCommand;
import com.zm.kilacraftAI.config.LanguageManager;
import com.zm.kilacraftAI.db.DatabaseManager;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * UsageCommand 输出构建测试（真实 H2，端到端覆盖用户数据 → 用量输出文本）。
 *
 * <p>buildPlayerLines / buildGlobalLines 是 /kila usage 三视图的核心逻辑（聚合查询 + 格式化）。
 * 本测试模拟多玩家技能调用与对话轮，断言输出的关键行（口径声明、对话轮、Top 技能、未找到玩家等）。</p>
 */
class UsageCommandBuildTest {

    /** 默认中文文案实例（LanguageManager 测试构造器，回退内置默认值） */
    private static final LanguageManager LM = new LanguageManager(new YamlConfiguration());

    private static Connection conn;
    private static MockedStatic<KilacraftAI> staticMock;
    private static final long NOW = 1_700_000_000_000L;
    private static final UUID UUID_A = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID UUID_B = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");

    @BeforeAll
    static void setup() throws SQLException {
        conn = DriverManager.getConnection("jdbc:h2:mem:usage;MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        try (Statement st = conn.createStatement()) {
            st.execute("CREATE TABLE kca_skill_log (id BIGINT AUTO_INCREMENT PRIMARY KEY, player_uuid VARCHAR(36) NOT NULL, skill_name VARCHAR(32) NOT NULL, action VARCHAR(64) NOT NULL DEFAULT '', entities TEXT, success BOOLEAN NOT NULL, result_message TEXT, trigger_message TEXT, execution_ms BIGINT, source VARCHAR(16) NOT NULL DEFAULT 'agent', created_at BIGINT NOT NULL, server_id VARCHAR(64) NOT NULL DEFAULT '')");
            st.execute("CREATE TABLE kca_conversation (id BIGINT AUTO_INCREMENT PRIMARY KEY, player_uuid VARCHAR(36) NOT NULL, role VARCHAR(16) NOT NULL, content TEXT NOT NULL, personality VARCHAR(32) NOT NULL DEFAULT '', source VARCHAR(16) NOT NULL DEFAULT 'chat', created_at BIGINT NOT NULL, server_id VARCHAR(64) NOT NULL DEFAULT '')");
            st.execute("CREATE TABLE kca_player_profile (uuid VARCHAR(36) PRIMARY KEY, name VARCHAR(16), first_login BIGINT NOT NULL DEFAULT 0, last_login BIGINT NOT NULL DEFAULT 0, last_logout BIGINT NOT NULL DEFAULT 0, login_count INT NOT NULL DEFAULT 0, total_playtime_ms BIGINT NOT NULL DEFAULT 0, last_world VARCHAR(64) DEFAULT '', last_x DOUBLE DEFAULT 0, last_y DOUBLE DEFAULT 0, last_z DOUBLE DEFAULT 0, last_greeting_time BIGINT NOT NULL DEFAULT 0, profile_data TEXT, profile_analyzed_at BIGINT NOT NULL DEFAULT 0, updated_at BIGINT NOT NULL DEFAULT 0)");
        }
        // resolvePlayerName 内部经 KilacraftAI.getInstance().getDatabaseManager().getTablePrefix() 取前缀；
        // 测试无真实插件，用 mockStatic 提供桩，loadByUuid 仍走本测试的真实 H2 连接。
        KilacraftAI plugin = mock(KilacraftAI.class);
        DatabaseManager dbm = mock(DatabaseManager.class);
        when(dbm.getTablePrefix()).thenReturn("kca_");
        when(plugin.getDatabaseManager()).thenReturn(dbm);
        staticMock = mockStatic(KilacraftAI.class);
        staticMock.when(KilacraftAI::getInstance).thenReturn(plugin);
    }

    @AfterAll
    static void teardown() throws SQLException {
        staticMock.close();
        conn.close();
    }

    @BeforeEach
    void clean() throws SQLException {
        try (Statement st = conn.createStatement()) {
            st.execute("DELETE FROM kca_skill_log");
            st.execute("DELETE FROM kca_conversation");
            st.execute("DELETE FROM kca_player_profile");
        }
    }

    private void insertSkill(UUID uuid, String skill, String action, boolean success) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO kca_skill_log (player_uuid, skill_name, action, entities, success, result_message, trigger_message, execution_ms, source, created_at, server_id) VALUES (?,?,?,?,?,?,?,?,?,?,?)")) {
            ps.setString(1, uuid.toString());
            ps.setString(2, skill);
            ps.setString(3, action);
            ps.setString(4, "{}");
            ps.setBoolean(5, success);
            ps.setString(6, "m");
            ps.setString(7, "t");
            ps.setLong(8, 10L);
            ps.setString(9, "agent");
            ps.setLong(10, NOW);
            ps.setString(11, "");
            ps.executeUpdate();
        }
    }

    private void insertTurn(UUID uuid) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO kca_conversation (player_uuid, role, content, personality, source, created_at, server_id) VALUES (?,?,?,?,?,?,?)")) {
            ps.setString(1, uuid.toString());
            ps.setString(2, "user");
            ps.setString(3, "hi");
            ps.setString(4, "");
            ps.setString(5, "chat");
            ps.setLong(6, NOW);
            ps.setString(7, "");
            ps.executeUpdate();
        }
    }

    private void insertProfile(UUID uuid, String name) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO kca_player_profile (uuid, name) VALUES (?, ?)")) {
            ps.setString(1, uuid.toString());
            ps.setString(2, name);
            ps.executeUpdate();
        }
    }

    private String join(List<String> lines) {
        return String.join("\n", lines);
    }

    // ========== buildPlayerLines ==========

    @Test
    @DisplayName("buildPlayerLines：已知玩家 → 含对话轮、技能调用、口径声明")
    void playerLines_known() throws SQLException {
        insertTurn(UUID_A);
        insertTurn(UUID_A);
        insertSkill(UUID_A, "market_query", "query", true);
        insertSkill(UUID_A, "market_query", "query", false);

        QueryTarget.Resolved target = new QueryTarget.Resolved(false, UUID_A, "Steve");
        String out = join(UsageCommand.buildPlayerLines(conn, "kca_", target, 0, NOW + 1, "7d", LM));

        assertTrue(out.contains("Steve"), "标题含玩家名");
        assertTrue(out.contains("对话轮数"), "含对话轮数行");
        assertTrue(out.contains("技能调用"), "含技能调用行");
        assertTrue(out.contains("market_query"), "含 Top 技能");
        assertTrue(out.contains("口径"), "含口径声明");
    }

    @Test
    @DisplayName("buildPlayerLines：无调用记录 → 仍输出（无 Top 技能段）")
    void playerLines_noSkills() throws SQLException {
        QueryTarget.Resolved target = new QueryTarget.Resolved(false, UUID_A, "Steve");
        String out = join(UsageCommand.buildPlayerLines(conn, "kca_", target, 0, NOW + 1, "7d", LM));
        assertTrue(out.contains("对话轮数"));
        assertFalse(out.contains("Top 技能"));
    }

    @Test
    @DisplayName("buildPlayerLines：离线玩家无画像 → 未找到玩家")
    void playerLines_offlineNotFound() throws SQLException {
        QueryTarget.Resolved target = new QueryTarget.Resolved(false, null, "Ghost");
        String out = join(UsageCommand.buildPlayerLines(conn, "kca_", target, 0, NOW + 1, "7d", LM));
        assertTrue(out.contains("未找到玩家"));
    }

    @Test
    @DisplayName("buildPlayerLines：离线玩家有画像 → 通过 UUID 反查成功")
    void playerLines_offlineFound() throws SQLException {
        insertProfile(UUID_A, "KnownOffline");
        insertSkill(UUID_A, "cmi", "home", true);

        QueryTarget.Resolved target = new QueryTarget.Resolved(false, null, "KnownOffline");
        String out = join(UsageCommand.buildPlayerLines(conn, "kca_", target, 0, NOW + 1, "7d", LM));
        assertTrue(out.contains("KnownOffline"));
        assertTrue(out.contains("cmi"));
    }

    // ========== buildGlobalLines ==========

    @Test
    @DisplayName("buildGlobalLines：多玩家 → 含总对话轮、总技能调用、活跃 Top、口径")
    void globalLines_multiPlayer() throws SQLException {
        insertTurn(UUID_A);
        insertTurn(UUID_A);
        insertTurn(UUID_B);
        for (int i = 0; i < 3; i++) insertSkill(UUID_A, "market_query", "query", true);
        insertSkill(UUID_B, "cmi", "home", true);
        insertProfile(UUID_A, "Steve");
        insertProfile(UUID_B, "Alex");

        String out = join(UsageCommand.buildGlobalLines(conn, "kca_", 0, NOW + 1, "7d", LM));
        assertTrue(out.contains("全服用量"));
        assertTrue(out.contains("对话轮数"));
        assertTrue(out.contains("技能调用"));
        assertTrue(out.contains("活跃玩家 Top"));
        assertTrue(out.contains("Steve"));
        assertTrue(out.contains("口径"));
    }

    @Test
    @DisplayName("buildGlobalLines：空库 → 仅标题与口径，无 Top 段")
    void globalLines_empty() throws SQLException {
        String out = join(UsageCommand.buildGlobalLines(conn, "kca_", 0, NOW + 1, "7d", LM));
        assertTrue(out.contains("全服用量"));
        assertFalse(out.contains("活跃玩家 Top"));
    }
}
