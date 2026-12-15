package com.zm.kilacraftAI.db.model;

import com.zm.kilacraftAI.common.enums.DatabaseTypeEnum;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * DatabaseConfig 默认值一致性测试。
 *
 * <p>验证代码 {@code @Builder.Default} 的兜底默认值与 database.yml 的默认配置一致。
 * 服主升级后若未同步更新配置文件，ConfigManager 读取缺失键时会回退到这里的默认值，
 * 必须确保回退行为与配置文件默认值（以及历史行为）一致。</p>
 *
 * @author Zm_Mmm
 * @since 2026-06-16
 */
class DatabaseConfigTest {

    @Test
    @DisplayName("H2 TCP 配置默认值与 database.yml 一致（安全默认 allow_others=false）")
    void h2TcpDefaultsMatchConfigFile() {
        DatabaseConfig c = DatabaseConfig.builder().type(DatabaseTypeEnum.H2).build();
        assertTrue(c.isH2TcpEnabled(), "h2.tcp.enabled 默认 true（与 database.yml 一致）");
        assertEquals(9092, c.getH2TcpPort(), "h2.tcp.port 默认 9092（与 database.yml 一致）");
        assertFalse(c.isH2TcpAllowOthers(), "h2.tcp.allow_others 默认 false（安全默认，与 database.yml 一致）");
    }

    @Test
    @DisplayName("基础默认值与 database.yml 一致")
    void baseDefaultsMatchConfigFile() {
        DatabaseConfig c = DatabaseConfig.builder().type(DatabaseTypeEnum.H2).build();
        assertEquals("data/kilacraft", c.getH2File(), "h2.file 默认 data/kilacraft");
        assertEquals("kca_", c.getTablePrefix(), "table_prefix 默认 kca_");
        assertEquals(0, c.getMaximumPoolSize(), "pool.maximum_pool_size 默认 0（自适应）");
        assertEquals(0, c.getMinimumIdle(), "pool.minimum_idle 默认 0（自适应）");
        assertEquals(10000, c.getConnectionTimeout());
        assertEquals(300000, c.getIdleTimeout());
        assertEquals(1800000, c.getMaxLifetime());
    }

    @Test
    @DisplayName("数据保留天数默认值")
    void retentionDefaults() {
        DatabaseConfig c = DatabaseConfig.builder().type(DatabaseTypeEnum.H2).build();
        assertEquals(60, c.getConversationRetentionDays());
        assertEquals(90, c.getEventRetentionDays());
        assertEquals(60, c.getSkillLogRetentionDays());
    }

    @Test
    @DisplayName("画像分析默认值") void profileDefaults() {
        DatabaseConfig c = DatabaseConfig.builder().type(DatabaseTypeEnum.H2).build();
        assertEquals(1, c.getProfileAnalysisIntervalDays());
        assertEquals(20, c.getProfileMinMessagesToTrigger());
        assertEquals(120, c.getProfileAnalysisTimeoutSeconds());
        assertTrue(c.isLoadHistoryOnLogin());
    }

    @Test
    @DisplayName("MySQL 默认连接参数与 database.yml 一致")
    void mysqlDefaultsMatchConfigFile() {
        DatabaseConfig c = DatabaseConfig.builder().type(DatabaseTypeEnum.MYSQL).build();
        assertEquals("localhost", c.getMysqlHost());
        assertEquals(3306, c.getMysqlPort());
        assertEquals("kilacraft_ai", c.getMysqlDatabase());
        assertEquals("root", c.getMysqlUsername());
        assertEquals("password", c.getMysqlPassword());
    }

    @Test
    @DisplayName("Builder 可覆盖 H2 TCP 配置")
    void builderOverrideH2Tcp() {
        DatabaseConfig c = DatabaseConfig.builder()
            .type(DatabaseTypeEnum.H2)
            .h2TcpEnabled(false)
            .h2TcpPort(12345)
            .h2TcpAllowOthers(true)
            .build();
        assertFalse(c.isH2TcpEnabled());
        assertEquals(12345, c.getH2TcpPort());
        assertTrue(c.isH2TcpAllowOthers());
    }

    @Test
    @DisplayName("H2 TCP 配置不纳入连接池重建判定（@EqualsAndHashCode.Include）")
    void h2TcpNotInEqualsAndHashCode() {
        // TCP 配置仅影响 TCP Server 启停，不应触发连接池重建（避免 reload 时无谓重建）
        DatabaseConfig a = DatabaseConfig.builder().type(DatabaseTypeEnum.H2).h2TcpPort(9092).build();
        DatabaseConfig b = DatabaseConfig.builder().type(DatabaseTypeEnum.H2).h2TcpPort(12345).build();
        assertEquals(a, b, "TCP 端口不同但其余连接参数相同 → 应判定为等价，无需重建连接池");
    }
}
