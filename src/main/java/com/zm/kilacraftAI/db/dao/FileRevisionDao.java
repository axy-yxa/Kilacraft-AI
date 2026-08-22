package com.zm.kilacraftAI.db.dao;

import com.zm.kilacraftAI.db.model.FileRevisionEntry;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * 文件版本史 DAO——file_revision 表的写入与查询。
 *
 * <p>查询路径与备份保留清理联动：备份文件被清理时经 {@link #deleteByBackupPath} 同步删行
 * （防悬空引用）；全量条目经 {@link #deleteOlderThan} 按保留天数剪枝（新文件写入产生的
 * 无备份条目也由此回收）。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-18
 */
public class FileRevisionDao {

    private final String tableName;

    public FileRevisionDao(String tablePrefix) {
        this.tableName = tablePrefix + "file_revision";
    }

    public void insert(Connection conn, FileRevisionEntry e) throws SQLException {
        String sql = "INSERT INTO " + tableName + " (file_path, server_id, player_uuid, change_type, old_backup_path, operation_id, source, old_lines, new_lines," + " diff_summary, skill_name, action, round, created_at)" + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, e.getFilePath());
            ps.setString(2, e.getServerId());
            ps.setString(3, e.getPlayerUuid());
            ps.setString(4, e.getChangeType());
            ps.setString(5, e.getOldBackupPath());
            ps.setString(6, e.getOperationId() == null ? "" : e.getOperationId());
            ps.setString(7, e.getSource() == null ? "FILE_OP" : e.getSource());
            ps.setInt(8, e.getOldLines());
            ps.setInt(9, e.getNewLines());
            ps.setString(10, truncate(e.getDiffSummary(), 4000));
            ps.setString(11, e.getSkillName() == null ? "" : e.getSkillName());
            ps.setString(12, e.getAction() == null ? "" : e.getAction());
            ps.setInt(13, e.getRound());
            ps.setLong(14, e.getCreatedAt());
            ps.executeUpdate();
        }
    }

    /**
     * 按文件查版本史（最新在前）。
     */
    public List<FileRevisionEntry> queryByFilePath(Connection conn, String filePath, int limit, String serverId) throws SQLException {
        String sql = "SELECT * FROM " + tableName + " WHERE file_path = ? AND server_id = ? ORDER BY created_at DESC, id DESC LIMIT ?";
        List<FileRevisionEntry> result = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, filePath);
            ps.setString(2, serverId);
            ps.setInt(3, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    result.add(mapRow(rs));
                }
            }
        }
        return result;
    }

    /**
     * 删除引用指定备份文件的条目（备份清理联动）。
     */
    public int deleteByBackupPath(Connection conn, String backupPath) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("DELETE FROM " + tableName + " WHERE old_backup_path = ?")) {
            ps.setString(1, backupPath);
            return ps.executeUpdate();
        }
    }

    public int deleteByBackupPath(Connection conn, String serverId, String backupPath) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("DELETE FROM " + tableName + " WHERE server_id = ? AND old_backup_path = ?")) {
            ps.setString(1, serverId);
            ps.setString(2, backupPath);
            return ps.executeUpdate();
        }
    }

    /**
     * 删除早于指定时间的条目（保留天数剪枝）。
     */
    public int deleteOlderThan(Connection conn, long timestampMillis) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("DELETE FROM " + tableName + " WHERE created_at < ?")) {
            ps.setLong(1, timestampMillis);
            return ps.executeUpdate();
        }
    }

    private FileRevisionEntry mapRow(ResultSet rs) throws SQLException {
        return new FileRevisionEntry(rs.getLong("id"), rs.getString("file_path"), rs.getString("server_id"), rs.getString("player_uuid"), rs.getString("change_type"), rs.getString("old_backup_path"), rs.getString("operation_id"), rs.getString("source"), rs.getInt("old_lines"), rs.getInt("new_lines"), rs.getString("diff_summary"), rs.getString("skill_name"), rs.getString("action"), rs.getInt("round"), rs.getLong("created_at"));
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
