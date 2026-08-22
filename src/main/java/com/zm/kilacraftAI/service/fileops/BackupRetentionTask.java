package com.zm.kilacraftAI.service.fileops;

import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.i18n.I18nService;
import com.zm.kilacraftAI.scheduler.ManagedTask;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;

/**
 * 备份保留清理任务——按文件保留 N 份 + 全局保留天数上限清理 backups 目录。
 *
 * <p>清理对象是 {@code backups/<时间戳>/<文件名>} 的逐写快照：同名文件按时间戳倒序保留
 * 前 retentionPerFile 份，且全部条目不得超过 retentionDays（以文件时间属性为准）；
 * 被删除的备份经 {@link FileRevisionStore#deleteByBackupPath} 同步删版本史条目（防悬空引用），
 * 全量版本史条目再按保留天数剪枝（回收新建文件类无备份条目）。空时间戳目录一并移除。</p>
 *
 * <p>纯文件系统操作，无主线程 API 依赖；store 为 null 或 DB 不可用时静默跳过版本史联动。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-18
 */
public final class BackupRetentionTask implements ManagedTask {

    private final Path backupRoot;
    private final FileRevisionStore store;
    private final java.util.function.IntSupplier retentionPerFileSupplier;
    private final java.util.function.IntSupplier retentionDaysSupplier;

    public BackupRetentionTask(Path backupRoot, FileRevisionStore store, java.util.function.IntSupplier retentionPerFileSupplier, java.util.function.IntSupplier retentionDaysSupplier) {
        this.backupRoot = backupRoot;
        this.store = store;
        this.retentionPerFileSupplier = retentionPerFileSupplier;
        this.retentionDaysSupplier = retentionDaysSupplier;
    }

    @Override
    public String name() {
        return I18nService.tr("备份保留清理");
    }

    @Override
    public String description() {
        return I18nService.tr("按保留份数与天数清理文件备份");
    }

    @Override
    public long delayTicks() {
        return 72000L;
    }

    @Override
    public long intervalTicks() {
        return 864000L;
    }

    @Override
    public int execute() {
        if (!Files.isDirectory(backupRoot)) {
            return 0;
        }
        int retentionPerFile = Math.max(1, retentionPerFileSupplier.getAsInt());
        int retentionDays = Math.max(0, retentionDaysSupplier.getAsInt());
        long cutoff = System.currentTimeMillis() - retentionDays * 24L * 3600L * 1000L;

        // 备份按规范化文件 token 分组，兼容旧版 timestamp/file 布局。
        Map<String, List<Path>> byFile = new HashMap<>();
        List<Path> tsDirs = new ArrayList<>();
        try (var dirs = Files.newDirectoryStream(backupRoot, Files::isDirectory)) {
            for (Path dir : dirs) {
                tsDirs.add(dir);
                try (var walk = Files.walk(dir, 4)) {
                    walk.filter(path -> !Files.isSymbolicLink(path)).filter(Files::isRegularFile).forEach(file -> byFile.computeIfAbsent(groupKey(backupRoot, file), k -> new ArrayList<>()).add(file));
                }
            }
        } catch (IOException e) {
            PluginLoggerUtil.debug("备份清理", I18nService.tr("扫描备份目录失败: {}"), e.getMessage());
            return 0;
        }
        Comparator<Path> byTimestamp = Comparator.comparing((Path p) -> backupRoot.relativize(p).getName(0).toString()).thenComparing(Path::toString);
        for (List<Path> files : byFile.values()) {
            files.sort(byTimestamp.reversed());
        }

        int deleted = 0;
        for (List<Path> files : byFile.values()) {
            for (int i = 0; i < files.size(); i++) {
                Path file = files.get(i);
                boolean beyondCount = i >= retentionPerFile;
                boolean tooOld = isOlderThan(file, cutoff);
                if (!beyondCount && !tooOld) {
                    continue;
                }
                try {
                    Files.deleteIfExists(file);
                    deleted++;
                    if (store != null) {
                        store.deleteByBackupPath(backupRoot.relativize(file).toString().replace('\\', '/'));
                    }
                } catch (IOException e) {
                    PluginLoggerUtil.debug("备份清理", I18nService.tr("删除备份失败: {}"), e.getMessage());
                }
            }
        }
        // 自底向上清理空目录（uuid 层 / token 层 / 时间戳层）。
        for (Path dir : tsDirs) {
            deleteDirIfEmptyRecursive(dir);
        }
        // 版本史条目按天数剪枝（回收新建文件类无备份条目）
        if (store != null && retentionDays > 0) {
            store.deleteOlderThan(cutoff);
        }
        if (deleted > 0) {
            PluginLoggerUtil.info("备份清理", I18nService.tr("清理备份 {} 份（每文件保留 {} 份 / {} 天）", deleted, retentionPerFile, retentionDays));
        }
        return deleted;
    }

    private static String groupKey(Path backupRoot, Path file) {
        Path relative = backupRoot.relativize(file);
        if (relative.getNameCount() >= 3) {
            return relative.getName(1).toString();
        }
        return file.getFileName().toString();
    }

    private static void deleteDirIfEmptyRecursive(Path dir) {
        try (var children = Files.newDirectoryStream(dir)) {
            for (Path child : children) {
                if (Files.isDirectory(child)) {
                    deleteDirIfEmptyRecursive(child);
                }
            }
        } catch (IOException ignored) {
            return;
        }
        try (var children = Files.newDirectoryStream(dir)) {
            if (!children.iterator().hasNext()) {
                Files.deleteIfExists(dir);
            }
        } catch (IOException ignored) {
            // 目录清理失败不影响主流程
        }
    }

    private static boolean isOlderThan(Path file, long cutoff) {
        try {
            BasicFileAttributes attrs = Files.readAttributes(file, BasicFileAttributes.class);
            return attrs.lastModifiedTime().toMillis() < cutoff;
        } catch (IOException e) {
            return false;
        }
    }
}
