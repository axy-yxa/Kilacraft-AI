package com.zm.kilacraftAI.service.fileops;

import com.zm.kilacraftAI.db.model.FileRevisionEntry;

import java.util.List;

/**
 * 文件版本史存储抽象——写入/查询/清理的统一入口。
 *
 * <p>生产实现 {@link DatabaseFileRevisionStore}（file_revision 表）；测试注入内存实现。
 * 写操作在文件落盘成功后由调用方经 record 登记（审计后写，不阻塞文件写主路径）。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-18
 */
public interface FileRevisionStore {

    /**
     * 登记一次文件写（内部异步落库，不阻塞调用方；DB 不可用时静默降级）。
     */
    void record(FileRevisionEntry entry);

    /**
     * 按文件查版本史（最新在前；在 IO 线程调用）。
     */
    List<FileRevisionEntry> listByFile(String filePath, int limit);

    /**
     * 删除引用指定备份路径的条目（备份保留清理联动）。
     */
    void deleteByBackupPath(String backupPath);

    /**
     * 删除早于指定时间的条目（保留天数剪枝）。
     */
    void deleteOlderThan(long timestampMillis);
}
