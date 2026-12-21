package com.zm.kilacraftAI.config;

import com.zm.kilacraftAI.common.util.ConfigResourceUtil;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * 配置重建日志：记录一次 schema 升级走到哪一步、归档在哪里，让中断后的重启能从安全点幂等续做。
 *
 * <p>作用等同预写日志——不重放操作，只回答「归档还在不在、做到哪一步」。标记文件是最后一步才写的提交点，
 * 中途任何崩溃之后标记仍是旧的；没有这份日志，重启时会把半完成的新文件当成旧版本再归档一次，
 * 并在「只保留最近 N 份」的清理里把真正有效的旧归档挤掉。</p>
 *
 * <p>属性文件写在归档目录下，临时文件 + 原子改名，崩溃后不会出现半截内容。</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-21
 */
final class ConfigRebuildJournal {

    /**
     * 日志文件名（归档目录下）
     */
    static final String FILE_NAME = ".rebuild-in-progress";

    /**
     * 已完成的最后一步：归档已提交、staging 已生成校验、活跃树已切换
     */
    enum Phase {
        BACKED_UP, STAGED, SWITCHED
    }

    /**
     * @param from            旧 schema 版本
     * @param to              新 schema 版本
     * @param backupDirectory 归档目录名（相对归档根目录）
     * @param backupFiles     归档里的文件数（不含说明文件），用于校验归档完整性
     * @param phase           已完成的最后一步
     */
    record Entry(int from, int to, String backupDirectory, int backupFiles, Phase phase) {
        Entry at(Phase next) {
            return new Entry(from, to, backupDirectory, backupFiles, next);
        }
    }

    private ConfigRebuildJournal() {
    }

    static Path file(Path dataFolder) {
        return dataFolder.resolve(ConfigArchiver.ROOT).resolve(FILE_NAME);
    }

    /**
     * 读取日志；不存在或无法解析时返回 {@code null}
     */
    static Entry read(Path dataFolder) {
        Path file = file(dataFolder);
        if (!Files.isRegularFile(file)) {
            return null;
        }
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            properties.load(reader);
        } catch (IOException | IllegalArgumentException e) {
            return null;
        }
        try {
            return new Entry(Integer.parseInt(properties.getProperty("from")), Integer.parseInt(properties.getProperty("to")), properties.getProperty("backup.dir"), Integer.parseInt(properties.getProperty("backup.files")), Phase.valueOf(properties.getProperty("phase")));
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * 写入日志（临时文件 + 原子改名）
     */
    static void write(Path dataFolder, Entry entry) throws IOException {
        String text = "from=" + entry.from() + "\n" + "to=" + entry.to() + "\n" + "backup.dir=" + entry.backupDirectory() + "\n" + "backup.files=" + entry.backupFiles() + "\n" + "phase=" + entry.phase() + "\n";
        ConfigResourceUtil.writeAtomically(file(dataFolder), text.getBytes(StandardCharsets.UTF_8));
    }

    static void delete(Path dataFolder) throws IOException {
        Files.deleteIfExists(file(dataFolder));
    }
}
