package com.zm.kilacraftAI.db.dao;

import java.sql.PreparedStatement;
import java.sql.SQLException;

/**
 * 隔离表读路径的 server_id 谓词。
 *
 * <p>群组服各子服共享同一数据库时，{@code server_id} 非空的子服只读取自己写入的行；
 * 为空（单机服、独立 H2）不追加任何条件。写入侧不经过这里——隔离表与 file_revision
 * 在落库时统一打上当前 server_id。</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-29
 */
public final class ServerScope {

    private ServerScope() {
    }

    /**
     * 追加在 WHERE 子句末尾的谓词片段，非空时形如 {@code " AND se.server_id = ?"}。
     */
    public static String clause(String column, String serverId) {
        return isActive(serverId) ? " AND " + column + " = ?" : "";
    }

    /**
     * 非空时绑定参数并返回下一个占位符下标，空则原样返回下标；调用顺序须与 {@link #clause} 的拼接顺序一致。
     */
    public static int bind(PreparedStatement ps, int index, String serverId) throws SQLException {
        if (!isActive(serverId)) {
            return index;
        }
        ps.setString(index, serverId);
        return index + 1;
    }

    private static boolean isActive(String serverId) {
        return serverId != null && !serverId.isEmpty();
    }
}
