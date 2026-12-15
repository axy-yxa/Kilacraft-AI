package com.zm.kilacraftAI.db;

import com.zm.kilacraftAI.common.enums.DatabaseTypeEnum;
import com.zm.kilacraftAI.db.model.DatabaseConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.*;

/**
 * DatabaseManager 单元测试。
 *
 * <p>聚焦 H1 相关的可单测逻辑：getConnection 守卫（provider 未就绪时抛 SQLException，而非 NPE）、
 * configEquals（决定 reload 是否重建连接池）。createProvider 的"局部变量构建后再发布"修复
 * 因内部 new 具体 Provider（H2Provider/MySQLProvider）且依赖运行时环境，属集成范畴，
 * 由代码审查 + 编译保证。</p>
 *
 * @author Zm_Mmm
 * @since 2026-06-16
 */
class DatabaseManagerTest {

    @Test
    @DisplayName("未初始化时 getConnection 抛 SQLException（而非 NPE）")
    void getConnectionBeforeInitThrowsSqlException() {
        DatabaseManager dm = new DatabaseManager();
        SQLException ex = assertThrows(SQLException.class, dm::getConnection);
        assertNotNull(ex.getMessage());
    }

    @Test
    @DisplayName("未初始化时 getTablePrefix 返回默认 kca_")
    void getTablePrefixDefault() {
        assertEquals("kca_", new DatabaseManager().getTablePrefix());
    }

    @Test
    @DisplayName("未初始化时 getPoolInfo 返回 N/A")
    void getPoolInfoNotInitialized() {
        assertEquals("N/A", new DatabaseManager().getPoolInfo());
    }

    @Test
    @DisplayName("configEquals：相同配置判定等价（跳过连接池重建）")
    void configEqualsSameConfig() throws Exception {
        DatabaseManager dm = new DatabaseManager();
        DatabaseConfig a = DatabaseConfig.builder().type(DatabaseTypeEnum.H2).build();
        DatabaseConfig b = DatabaseConfig.builder().type(DatabaseTypeEnum.H2).build();
        assertTrue(invokeConfigEquals(dm, a, b));
    }

    @Test
    @DisplayName("configEquals：类型不同判定不等价")
    void configEqualsDifferentType() throws Exception {
        DatabaseManager dm = new DatabaseManager();
        DatabaseConfig a = DatabaseConfig.builder().type(DatabaseTypeEnum.H2).build();
        DatabaseConfig b = DatabaseConfig.builder().type(DatabaseTypeEnum.MYSQL).mysqlHost("x").build();
        assertFalse(invokeConfigEquals(dm, a, b));
    }

    @Test
    @DisplayName("configEquals：null 处理（含 a==a、单边 null、双 null）")
    void configEqualsNullHandling() throws Exception {
        DatabaseManager dm = new DatabaseManager();
        DatabaseConfig a = DatabaseConfig.builder().type(DatabaseTypeEnum.H2).build();
        assertTrue(invokeConfigEquals(dm, a, a));
        assertFalse(invokeConfigEquals(dm, a, null));
        assertFalse(invokeConfigEquals(dm, null, a));
        assertTrue(invokeConfigEquals(dm, null, null));
    }

    private boolean invokeConfigEquals(DatabaseManager dm, DatabaseConfig a, DatabaseConfig b) throws Exception {
        Method m = DatabaseManager.class.getDeclaredMethod("configEquals", DatabaseConfig.class, DatabaseConfig.class);
        m.setAccessible(true);
        return (boolean) m.invoke(dm, a, b);
    }
}
