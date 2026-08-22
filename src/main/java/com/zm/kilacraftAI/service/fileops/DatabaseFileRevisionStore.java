package com.zm.kilacraftAI.service.fileops;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.db.DatabaseManager;
import com.zm.kilacraftAI.db.dao.FileRevisionDao;
import com.zm.kilacraftAI.db.model.FileRevisionEntry;
import com.zm.kilacraftAI.i18n.I18nService;

import java.util.Collections;
import java.util.List;

/**
 * file_revision 表的存储实现。
 *
 * <p>record 在写入调用方线程同步插入（文件落盘后版本史立即可查，file_revert 不会
 * 因异步延迟查不到刚写入的版本）；插入失败仅告警不影响文件写主路径（文件已写入是事实，
 * 回滚能力缺失需管理员关注）。查询与清理同步执行。DatabaseManager 未初始化（测试/降级
 * 启动）时全部静默降级——文件操作本身不依赖版本史。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-18
 */
public final class DatabaseFileRevisionStore implements FileRevisionStore {

    private final KilacraftAI plugin;

    public DatabaseFileRevisionStore(KilacraftAI plugin) {
        this.plugin = plugin;
    }

    @Override
    public void record(FileRevisionEntry entry) {
        DatabaseManager db = plugin != null ? plugin.getDatabaseManager() : null;
        if (db == null || entry.getPlayerUuid() == null) {
            return;
        }
        // serverId 由存储层按当前子服配置填充（调用方不感知多子服隔离）
        String serverId = db.getConfig().getServerId() != null ? db.getConfig().getServerId() : "";
        FileRevisionEntry complete = new FileRevisionEntry(entry.getId(), entry.getFilePath(), serverId, entry.getPlayerUuid(), entry.getChangeType(), entry.getOldBackupPath(), entry.getOperationId(), entry.getSource(), entry.getOldLines(), entry.getNewLines(), entry.getDiffSummary(), entry.getSkillName(), entry.getAction(), entry.getRound(), entry.getCreatedAt());
        try (var conn = db.getConnection()) {
            new FileRevisionDao(db.getTablePrefix()).insert(conn, complete);
        } catch (Exception e) {
            PluginLoggerUtil.warn("文件操作", I18nService.tr("写入文件版本史失败，文件已写入但回滚记录可能不可用: {}", e.getMessage()));
        }
    }

    @Override
    public List<FileRevisionEntry> listByFile(String filePath, int limit) {
        DatabaseManager db = plugin != null ? plugin.getDatabaseManager() : null;
        if (db == null) {
            return Collections.emptyList();
        }
        try (var conn = db.getConnection()) {
            return new FileRevisionDao(db.getTablePrefix()).queryByFilePath(conn, filePath, limit, db.getConfig().getServerId() != null ? db.getConfig().getServerId() : "");
        } catch (Exception e) {
            PluginLoggerUtil.debug("文件操作", I18nService.tr("查询文件版本史失败: {}", e.getMessage()));
            return Collections.emptyList();
        }
    }

    @Override
    public void deleteByBackupPath(String backupPath) {
        DatabaseManager db = plugin != null ? plugin.getDatabaseManager() : null;
        if (db == null) {
            return;
        }
        try (var conn = db.getConnection()) {
            String serverId = db.getConfig().getServerId() != null ? db.getConfig().getServerId() : "";
            new FileRevisionDao(db.getTablePrefix()).deleteByBackupPath(conn, serverId, backupPath);
        } catch (Exception e) {
            PluginLoggerUtil.debug("文件操作", I18nService.tr("清理文件版本史失败: {}", e.getMessage()));
        }
    }

    @Override
    public void deleteOlderThan(long timestampMillis) {
        DatabaseManager db = plugin != null ? plugin.getDatabaseManager() : null;
        if (db == null) {
            return;
        }
        try (var conn = db.getConnection()) {
            new FileRevisionDao(db.getTablePrefix()).deleteOlderThan(conn, timestampMillis);
        } catch (Exception e) {
            PluginLoggerUtil.debug("文件操作", I18nService.tr("清理文件版本史失败: {}", e.getMessage()));
        }
    }
}
