package com.zm.kilacraftAI.config;

import com.zm.kilacraftAI.service.fileops.BackupRetentionTask;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link ConfigArchiver} 的行为契约：归档范围取宽（含第三方与来源不明的文件）、运行数据不进归档；
 * 先写临时目录、校验后原子改名，失败不留任何目录；只保留最近两份；与 AI 文件编辑备份的日清理互不触碰。
 *
 * @author Zm_Mmm
 * @since 2026-12-21
 */
class ConfigArchiverTest {

    @TempDir
    Path dataFolder;

    private void touch(String relative, String content) throws IOException {
        Path target = dataFolder.resolve(relative);
        Files.createDirectories(target.getParent());
        Files.writeString(target, content, StandardCharsets.UTF_8);
    }

    private static List<String> names(Path directory) throws IOException {
        try (var stream = Files.list(directory)) {
            return stream.map(path -> path.getFileName().toString()).sorted().toList();
        }
    }

    @Test
    @DisplayName("归档范围：功能配置、语言类文件、skills 全部文件（含第三方）、commands 整目录、遗留 i18n、未知顶层文件；运行数据不进")
    void scopeCoversConfigAndLeavesRuntimeDataOut() throws IOException {
        touch("config.yml", "a");
        touch("output.yml", "a");
        touch("language.yml", "a");
        touch("language_en.yml", "a");
        touch("intent_prompts_en.yml", "a");
        touch("personalities.yml", "a");
        touch("skills/bukkit/BukkitStatsSkill.yml", "a");
        touch("skills/bukkit/BukkitStatsSkill_en.yml", "a");
        touch("skills/myplugin/MySkill.yml", "a");
        touch("commands/commands.md", "a");
        touch("commands/commands_en.md", "a");
        touch("commands/commands.md.bak", "a");
        touch("i18n/messages_en.yml", "a");
        touch("my-notes.yml", "a");
        touch("custom.json", "a");
        touch("config-schema-version", "schema=3");
        touch("config.yml.123.tmp", "half");
        touch("data/kilacraft.mv.db", "db");
        touch("logs/latest.log", "log");
        touch("backups/x/llm.yml", "b");
        touch("exports/en/language.yml", "e");
        touch("knowledge/doc.txt", "k");

        List<String> scope = new ConfigArchiver(dataFolder).collectScope();

        assertEquals(List.of("commands/commands.md", "commands/commands.md.bak", "commands/commands_en.md", "config.yml", "custom.json", "i18n/messages_en.yml",
                "intent_prompts_en.yml", "language.yml", "language_en.yml", "my-notes.yml", "output.yml", "personalities.yml",
                "skills/bukkit/BukkitStatsSkill.yml", "skills/bukkit/BukkitStatsSkill_en.yml", "skills/myplugin/MySkill.yml"), scope);
    }

    @Test
    @DisplayName("全新安装（数据目录为空）：范围为空，归档目录只有说明文件")
    void emptyDataFolderArchivesOnlyTheReadme() throws IOException {
        Path archive = new ConfigArchiver(dataFolder).archive(2, 3, null);

        assertEquals(List.of(ConfigArchiver.README), names(archive));
        assertTrue(Files.isDirectory(dataFolder.resolve("config-backups")));
    }

    @Test
    @DisplayName("归档保持相对路径与字节内容，目录名为 v<from>-to-v<to>-<时间戳>，说明文件含版本、时间、文件数与密钥提醒")
    void archiveKeepsRelativePathsAndWritesReadme() throws IOException {
        touch("config.yml", "settings:\n  language: en\n");
        touch("skills/myplugin/My Skill.yml", "description: 第三方\n");

        Path archive = new ConfigArchiver(dataFolder).archive(2, 3, "2.3.0");

        assertTrue(ConfigArchiver.isArchiveName(archive.getFileName().toString()), archive.getFileName().toString());
        assertTrue(archive.getFileName().toString().startsWith("v2-to-v3-"));
        assertEquals("settings:\n  language: en\n", Files.readString(archive.resolve("config.yml"), StandardCharsets.UTF_8));
        assertEquals("description: 第三方\n", Files.readString(archive.resolve("skills/myplugin/My Skill.yml"), StandardCharsets.UTF_8));
        String readme = Files.readString(archive.resolve(ConfigArchiver.README), StandardCharsets.UTF_8);
        assertTrue(readme.contains("v2") && readme.contains("v3") && readme.contains("2.3.0"), readme);
        assertTrue(readme.replaceAll("\\s+", " ").contains("Files : 2"), readme);
        assertTrue(readme.contains("API keys and database passwords"), readme);
        assertEquals(List.of("README.txt", "config.yml", "skills"), names(archive));
    }

    @Test
    @DisplayName("旧插件版本未知时说明文件写 unknown")
    void unknownOldVersionIsStated() {
        assertTrue(ConfigArchiver.readme(2, 3, null, 0, java.time.LocalDateTime.of(2026, 12, 21, 10, 0)).contains("unknown / 未知"));
    }

    @Test
    @DisplayName("保留最近两份：第三份归档校验成功后才删掉最旧的一份")
    void keepsTheNewestTwoArchives() throws IOException {
        touch("config.yml", "a");
        ConfigArchiver archiver = new ConfigArchiver(dataFolder);
        Path first = archiver.archive(2, 3, null);
        Path second = archiver.archive(2, 3, null);
        assertEquals(2, names(archiver.root()).size());
        assertTrue(Files.exists(first) && Files.exists(second));

        Path third = archiver.archive(2, 3, null);

        assertEquals(List.of(second.getFileName().toString(), third.getFileName().toString()), names(archiver.root()));
        assertFalse(Files.exists(first), "最旧的一份被清理");
    }

    @Test
    @DisplayName("归档失败：校验不通过时不留临时目录、不产生正式归档，源文件不受影响")
    void failedArchiveLeavesNothingBehind() throws IOException {
        touch("config.yml", "a");
        ConfigArchiver archiver = new ConfigArchiver(dataFolder);

        assertThrows(IOException.class, () -> archiver.archive(List.of("config.yml", "missing.yml"), 2, 3, null));

        assertEquals(List.of(), names(archiver.root()));
        assertEquals("a", Files.readString(dataFolder.resolve("config.yml"), StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("隔离：AI 文件编辑备份的日清理按保留 0 天执行后，config-backups/ 内容不变")
    void backupRetentionDoesNotTouchConfigArchives() throws IOException {
        touch("config.yml", "a");
        ConfigArchiver archiver = new ConfigArchiver(dataFolder);
        archiver.archive(2, 3, null);
        archiver.archive(2, 3, null);
        List<String> before = names(archiver.root());
        Path backups = Files.createDirectories(dataFolder.resolve("backups/20260101-000000"));
        Files.writeString(backups.resolve("llm.yml"), "old", StandardCharsets.UTF_8);
        Files.setLastModifiedTime(backups.resolve("llm.yml"), java.nio.file.attribute.FileTime.from(java.time.Instant.parse("2020-01-01T00:00:00Z")));

        new BackupRetentionTask(dataFolder.resolve("backups"), null, () -> 1, () -> 1).execute();

        assertEquals(before, names(archiver.root()));
        assertFalse(Files.exists(backups.resolve("llm.yml")), "对照组：超期的 AI 文件备份被清理");
    }
}
