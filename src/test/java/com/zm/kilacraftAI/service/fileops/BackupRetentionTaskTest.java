package com.zm.kilacraftAI.service.fileops;

import com.zm.kilacraftAI.db.model.FileRevisionEntry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 备份保留清理契约：每文件保留 N 份 + 天数上限、空目录清理、版本史联动删除与天数剪枝。
 *
 * @author Zm_Mmm
 * @since 2026-08-18
 */
class BackupRetentionTaskTest {

    @TempDir
    Path backupRoot;

    @TempDir
    Path unused;

    private Path writeBackup(String tsDir, String fileName, long lastModifiedMillis) throws IOException {
        Path dir = backupRoot.resolve(tsDir);
        Files.createDirectories(dir);
        Path file = dir.resolve(fileName);
        Files.writeString(file, "v");
        Files.setLastModifiedTime(file, FileTime.fromMillis(lastModifiedMillis));
        return file;
    }

    @Test
    void keepsRecentCountAndPrunesOlderWithStoreLinkage() throws IOException {
        InMemoryFileRevisionStore store = new InMemoryFileRevisionStore();
        long now = System.currentTimeMillis();
        long day = 24L * 3600 * 1000;

        Path keep1 = writeBackup("20260818-100000", "config.yml", now - day);
        Path keep2 = writeBackup("20260818-120000", "config.yml", now - day);
        Path old = writeBackup("20260801-100000", "config.yml", now - 40L * day);
        Path other = writeBackup("20260810-100000", "other.yml", now - day);

        // 版本史条目与备份一一对应（old 那条需被联动删除）
        store.record(entry("config.yml", keep1));
        store.record(entry("config.yml", keep2));
        store.record(entry("config.yml", old));
        store.record(entry("other.yml", other));

        BackupRetentionTask task = new BackupRetentionTask(backupRoot, store, () -> 2, () -> 30);
        int deleted = task.execute();

        assertEquals(1, deleted, "只删超保留份数的 config 备份（2 份保留）+ 超 30 天的 old？——预期：old 超天数被删，other 保留");
        assertTrue(Files.exists(keep1) && Files.exists(keep2) && Files.exists(other));
        assertFalse(Files.exists(old));
        assertEquals(3, store.all().size(), "old 对应条目被联动删除");
    }

    @Test
    void countLimitPrunesBeyondN() throws IOException {
        InMemoryFileRevisionStore store = new InMemoryFileRevisionStore();
        long now = System.currentTimeMillis();
        Path b1 = writeBackup("20260818-080000", "config.yml", now);
        Path b2 = writeBackup("20260818-090000", "config.yml", now);
        Path b3 = writeBackup("20260818-100000", "config.yml", now);
        Path b4 = writeBackup("20260818-110000", "config.yml", now);
        store.record(entry("config.yml", b1));
        store.record(entry("config.yml", b2));
        store.record(entry("config.yml", b3));
        store.record(entry("config.yml", b4));

        BackupRetentionTask task = new BackupRetentionTask(backupRoot, store, () -> 2, () -> 365);
        int deleted = task.execute();

        assertEquals(2, deleted, "按份数保留 2 份，删除更早的 2 份");
        assertTrue(Files.exists(b3) && Files.exists(b4), "最新两份保留");
        assertEquals(2, store.all().size());
    }

    @Test
    void missingBackupRootIsNoOp() {
        InMemoryFileRevisionStore store = new InMemoryFileRevisionStore();
        BackupRetentionTask task = new BackupRetentionTask(unused.resolve("nope"), store, () -> 2, () -> 30);
        assertEquals(0, task.execute());
    }

    private static FileRevisionEntry entry(String filePath, Path backupFile) {
        String backupRel = backupFile.getParent().getFileName() + "/" + backupFile.getFileName();
        return new FileRevisionEntry(0, filePath, "", "test-uuid", "edit", backupRel,
                1, 1, "- a\n+ b", "file_ops", "file_edit", 1, System.currentTimeMillis());
    }
}
