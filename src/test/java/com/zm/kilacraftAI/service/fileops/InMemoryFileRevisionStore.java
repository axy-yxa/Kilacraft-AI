package com.zm.kilacraftAI.service.fileops;

import com.zm.kilacraftAI.db.model.FileRevisionEntry;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 内存版文件版本史存储（测试桩）——record 即时落内存并分配自增 id，供 file_revert /
 * 备份保留清理的单元测试注入。
 *
 * @author Zm_Mmm
 * @since 2026-08-18
 */
public final class InMemoryFileRevisionStore implements FileRevisionStore {

    private final List<FileRevisionEntry> entries = new ArrayList<>();
    private final AtomicLong idCounter = new AtomicLong();

    @Override
    public void record(FileRevisionEntry entry) {
        long id = idCounter.incrementAndGet();
        entries.add(new FileRevisionEntry(id, entry.getFilePath(), entry.getServerId(),
                entry.getPlayerUuid(), entry.getChangeType(), entry.getOldBackupPath(),
                entry.getOldLines(), entry.getNewLines(), entry.getDiffSummary(),
                entry.getSkillName(), entry.getAction(), entry.getRound(), entry.getCreatedAt()));
    }

    @Override
    public List<FileRevisionEntry> listByFile(String filePath, int limit) {
        List<FileRevisionEntry> result = new ArrayList<>();
        for (int i = entries.size() - 1; i >= 0 && result.size() < limit; i--) {
            if (entries.get(i).getFilePath().equals(filePath)) {
                result.add(entries.get(i));
            }
        }
        return result;
    }

    @Override
    public void deleteByBackupPath(String backupPath) {
        entries.removeIf(e -> backupPath.equals(e.getOldBackupPath()));
    }

    @Override
    public void deleteOlderThan(long timestampMillis) {
        entries.removeIf(e -> e.getCreatedAt() < timestampMillis);
    }

    public List<FileRevisionEntry> all() {
        return List.copyOf(entries);
    }
}
