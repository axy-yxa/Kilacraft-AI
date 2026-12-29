package com.zm.kilacraftAI.db.dao;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;

/**
 * 会话 DAO——kca_conversation_session 表的 CRUD 与列表查询。
 *
 * <p>空会话行不进列表（EXISTS 过滤，懒创建下属防御）；{@code last_message_at} 由持久化层
 * 刷盘时维护，列表按其倒序。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-23
 */
public class ConversationSessionDao {

    private final String tablePrefix;

    public ConversationSessionDao(String tablePrefix) {
        this.tablePrefix = tablePrefix;
    }

    /**
     * 会话条目（列表/查找返回值）。
     */
    public record SessionEntry(long id, String title, long createdAt, long lastMessageAt) {
    }

    /**
     * 插入会话行，返回自增 id。
     */
    public long insert(Connection conn, String playerUuid, String title, long createdAt, long lastMessageAt, String serverId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("INSERT INTO " + tablePrefix + "conversation_session (player_uuid, title, created_at, last_message_at, server_id) VALUES (?, ?, ?, ?, ?)", Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, playerUuid);
            ps.setString(2, title != null ? title : "");
            ps.setLong(3, createdAt);
            ps.setLong(4, lastMessageAt);
            ps.setString(5, serverId != null ? serverId : "");
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (keys.next()) {
                    return keys.getLong(1);
                }
            }
        }
        throw new SQLException("会话插入未返回自增主键");
    }

    /**
     * 分页列出玩家的会话（仅含有消息的会话，按最近消息倒序）。
     *
     * @param serverId 本服 server_id，非空时只列本服创建的会话
     */
    public List<SessionEntry> listSessions(Connection conn, String playerUuid, String serverId, int offset, int limit) throws SQLException {
        String sql = "SELECT s.id, s.title, s.created_at, s.last_message_at FROM " + tablePrefix + "conversation_session s " + "WHERE s.player_uuid = ?" + ServerScope.clause("s.server_id", serverId) + " AND EXISTS (SELECT 1 FROM " + tablePrefix + "conversation c WHERE c.session_id = s.id) " + "ORDER BY s.last_message_at DESC, s.id DESC LIMIT ? OFFSET ?";
        List<SessionEntry> results = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, playerUuid);
            int idx = ServerScope.bind(ps, 2, serverId);
            ps.setInt(idx, limit);
            ps.setInt(idx + 1, offset);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    results.add(new SessionEntry(rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getLong(4)));
                }
            }
        }
        return results;
    }

    /**
     * 统计玩家会话总数（仅含有消息的；列表分页总页数）。
     */
    public int countSessions(Connection conn, String playerUuid, String serverId) throws SQLException {
        String sql = "SELECT COUNT(*) FROM " + tablePrefix + "conversation_session s " + "WHERE s.player_uuid = ?" + ServerScope.clause("s.server_id", serverId) + " AND EXISTS (SELECT 1 FROM " + tablePrefix + "conversation c WHERE c.session_id = s.id)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, playerUuid);
            ServerScope.bind(ps, 2, serverId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) return rs.getInt(1);
            }
        }
        return 0;
    }

    /**
     * 按 id 查会话（不存在返回 null）。
     *
     * <p>内部原语：无归属过滤，调用方必须自行保证归属语义（对外暴露须经
     * {@link #isOwnedBy} 校验）。</p>
     */
    public SessionEntry findById(Connection conn, long sessionId) throws SQLException {
        String sql = "SELECT id, title, created_at, last_message_at FROM " + tablePrefix + "conversation_session WHERE id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, sessionId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return new SessionEntry(rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getLong(4));
                }
            }
        }
        return null;
    }

    /**
     * 会话是否属于该玩家。
     *
     * <p>归属校验是数据隔离红线：SESSION_SWITCH / USER_INPUT / OPEN_UI 恢复携带的
     * sessionId 必须经此验证，防止伪造他人会话 id 读写他人历史。</p>
     *
     * <p>server_id 非空时还要求会话由本服创建：群组服里客户端进程切服后携带的仍是
     * 上一个子服的会话 id，按不属于本人处理，由调用方回落到新会话。</p>
     */
    public boolean isOwnedBy(Connection conn, long sessionId, String playerUuid, String serverId) throws SQLException {
        String sql = "SELECT 1 FROM " + tablePrefix + "conversation_session WHERE id = ? AND player_uuid = ?" + ServerScope.clause("server_id", serverId);
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, sessionId);
            ps.setString(2, playerUuid);
            ServerScope.bind(ps, 3, serverId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    /**
     * 维护最近消息时间（GREATEST 防回退；随刷盘批量调用，每会话一条 UPDATE）。
     */
    public void updateLastMessageAt(Connection conn, long sessionId, long timestamp) throws SQLException {
        String sql = "UPDATE " + tablePrefix + "conversation_session SET last_message_at = GREATEST(last_message_at, ?) WHERE id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, timestamp);
            ps.setLong(2, sessionId);
            ps.executeUpdate();
        }
    }

    /**
     * 删除过期会话（last_message_at 早于 cutoff，与对话 retentionDays 对齐）。
     */
    public int deleteExpired(Connection conn, long beforeTime) throws SQLException {
        String sql = "DELETE FROM " + tablePrefix + "conversation_session WHERE last_message_at < ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, beforeTime);
            return ps.executeUpdate();
        }
    }

    /**
     * 删除超过保留期的空会话行（无消息且创建早于 cutoff——防御性清理）。
     */
    public int deleteEmptyBefore(Connection conn, long beforeTime) throws SQLException {
        String sessionTable = tablePrefix + "conversation_session";
        String sql = "DELETE FROM " + sessionTable + " WHERE created_at < ? AND NOT EXISTS (SELECT 1 FROM " + tablePrefix + "conversation c WHERE c.session_id = " + sessionTable + ".id)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setLong(1, beforeTime);
            return ps.executeUpdate();
        }
    }
}
