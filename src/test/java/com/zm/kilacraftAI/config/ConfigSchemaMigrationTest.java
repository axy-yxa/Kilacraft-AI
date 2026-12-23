package com.zm.kilacraftAI.config;

import com.zm.kilacraftAI.common.util.ConfigResourceUtil;
import com.zm.kilacraftAI.i18n.LanguageRegistry;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link ConfigSchemaMigration#prepare} 的状态机，用 v2.3.0 出厂文件当旧安装：旧版升级（归档、清除、重建、
 * 改名、写标记）、崩溃后续做、归档不完整时中止、标记为当前或更高版本时的行为、全新安装不碰旧归档。
 * 「JAR」是测试类路径上的 3.0.0 出厂资源。
 *
 * @author Zm_Mmm
 * @since 2026-12-21
 */
class ConfigSchemaMigrationTest {

    private static final Path FIXTURES = Path.of("src/test/resources/fixtures/v2.3.0");
    private static final String VERSION = "3.0.0";
    private static final String CUSTOM_COMMAND = """

            ## home
            说明: 回到已设置的家
            示例: home
            权限: essentials.home
            关键词: 回家
            """;

    @TempDir
    Path temp;

    private Path dataFolder;

    @BeforeEach
    void setUp() throws IOException {
        dataFolder = Files.createDirectories(temp.resolve("data"));
    }

    @AfterEach
    void reset() {
        LanguageRegistry.configure("zh");
        ConfigResourceUtil.invalidateCatalogs();
    }

    private void copy(String relative) throws IOException {
        Path target = dataFolder.resolve(relative);
        Files.createDirectories(target.getParent());
        Files.copy(FIXTURES.resolve(relative), target, StandardCopyOption.REPLACE_EXISTING);
    }

    /**
     * 摆出一份 2.3.0 安装：功能配置两种语言相同；{@code englishCopies} 为真时是英文服（语言类文件只带 _en 副本），
     * 否则是中文服（只带基础文件）
     */
    private void install230(boolean englishCopies) throws IOException {
        try (Stream<Path> files = Files.walk(FIXTURES)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                String relative = FIXTURES.relativize(file).toString().replace('\\', '/');
                boolean functional = FunctionalConfigFiles.FILES.contains(relative);
                boolean english = relative.contains("_en.");
                if (functional || english == englishCopies) {
                    copy(relative);
                }
            }
        }
        setLanguage(englishCopies ? "en" : "zh");
    }

    private void write(String relative, String content) throws IOException {
        Path target = dataFolder.resolve(relative);
        Files.createDirectories(target.getParent());
        Files.writeString(target, content, StandardCharsets.UTF_8);
    }

    private String read(String relative) throws IOException {
        return Files.readString(dataFolder.resolve(relative), StandardCharsets.UTF_8);
    }

    private static String fixture(String relative) throws IOException {
        return Files.readString(FIXTURES.resolve(relative), StandardCharsets.UTF_8);
    }

    private void setLanguage(String language) throws IOException {
        Path config = dataFolder.resolve("config.yml");
        Files.writeString(config, Files.readString(config, StandardCharsets.UTF_8).replaceAll("(?m)^  language: .*$", "  language: " + language), StandardCharsets.UTF_8);
    }

    private ConfigSchemaMigration.Outcome prepare(String language) {
        return prepare(language, (from, archive, staging) -> List.of());
    }

    private ConfigSchemaMigration.Outcome prepare(String language, ConfigRebuilder.Contribution contribution) {
        LanguageRegistry.configure(language);
        return ConfigSchemaMigration.prepare(getClass().getClassLoader(), dataFolder, VERSION, List.of(contribution));
    }

    private List<String> archives() throws IOException {
        Path root = dataFolder.resolve(ConfigArchiver.ROOT);
        if (!Files.isDirectory(root)) {
            return List.of();
        }
        try (Stream<Path> dirs = Files.list(root)) {
            return dirs.filter(Files::isDirectory).map(path -> path.getFileName().toString()).filter(ConfigArchiver::isArchiveName).sorted().toList();
        }
    }

    private List<String> files() throws IOException {
        try (Stream<Path> all = Files.walk(dataFolder)) {
            return all.filter(Files::isRegularFile).map(path -> dataFolder.relativize(path).toString().replace('\\', '/')).filter(path -> !path.startsWith(ConfigArchiver.ROOT + "/")).sorted().toList();
        }
    }

    private void assertNewLayout(String language) throws IOException {
        for (String file : FunctionalConfigFiles.FILES) {
            assertTrue(Files.isRegularFile(dataFolder.resolve(file)), file + " 应已生成");
            YamlConfiguration config = YamlConfiguration.loadConfiguration(dataFolder.resolve(file).toFile());
            for (String key : config.getKeys(true)) {
                assertFalse(key.endsWith("_en"), file + " 的 " + key + " 不应带语言后缀");
            }
        }
        assertTrue(files().stream().filter(path -> path.matches("(language|intent_prompts|personalities).*\\.yml")).allMatch("personalities.yml"::equals), "旧的语言类文件应被清除，只允许留下人格转换器写出的稀疏 personalities.yml: " + files());
        assertFalse(Files.exists(dataFolder.resolve("skills")), "只含插件生成文件的 skills/ 目录应被清掉");
        assertFalse(Files.exists(dataFolder.resolve(ConfigArchiver.ROOT).resolve(ConfigRebuilder.STAGING)));
        assertFalse(Files.exists(ConfigRebuildJournal.file(dataFolder)));
        ConfigSchemaMarker.Marker marker = ConfigSchemaMarker.read(dataFolder);
        assertEquals(ConfigSchemaMarker.CURRENT_SCHEMA, marker.schema());
        assertEquals(language, marker.language());
        assertEquals(VERSION, marker.plugin());
    }

    private String thinkingMessage() {
        return YamlConfiguration.loadConfiguration(dataFolder.resolve("config.yml").toFile()).getString("messages.thinking_message");
    }

    @Test
    @DisplayName("zh 2.3.0 标准升级：旧配置整树归档；活跃目录换成 3.0.0 生成的中文配置；命令文档保留；写标记")
    void chineseInstallIsArchivedAndRebuilt() throws IOException {
        install230(false);

        ConfigSchemaMigration.Outcome outcome = prepare("zh");

        assertTrue(outcome.upgraded());
        assertEquals(List.of(outcome.archive().getFileName().toString()), archives());
        assertTrue(outcome.archive().getFileName().toString().startsWith("v2-to-v3-"));
        assertEquals(dataFolder.resolve(ConfigArchiver.ROOT).resolve(archives().get(0)), outcome.archive());
        assertTrue(Files.readString(outcome.archive().resolve("llm.yml"), StandardCharsets.UTF_8).contains("_en:"), "归档保留带 _en 字段的旧文件");
        assertTrue(Files.isRegularFile(outcome.archive().resolve("language.yml")));
        assertTrue(Files.isRegularFile(outcome.archive().resolve("skills/bukkit/BukkitStatsSkill.yml")));
        assertTrue(Files.isRegularFile(outcome.archive().resolve("commands/commands.md")));
        assertTrue(Files.isRegularFile(outcome.archive().resolve(ConfigArchiver.README)));

        assertNewLayout("zh");
        assertEquals("正在思考中...", thinkingMessage());
        assertEquals(fixture("commands/commands.md"), read("commands/commands.md"), "命令文档此阶段原样保留，内置段由命令文档同步器对齐");
    }

    @Test
    @DisplayName("en 2.3.0 升级：commands_en.md 改名为 commands.md 且自定义段保留；功能配置生成为英文；_en 副本全部清除")
    void englishInstallRenamesTheCommandDocument() throws IOException {
        install230(true);
        String customEnglish = fixture("commands/commands_en.md") + CUSTOM_COMMAND;
        write("commands/commands_en.md", customEnglish);

        ConfigSchemaMigration.Outcome outcome = prepare("en");

        assertTrue(outcome.upgraded());
        assertEquals(customEnglish, read("commands/commands.md"), "改名的文件逐字保留，包括自定义段");
        assertFalse(Files.exists(dataFolder.resolve("commands/commands_en.md")));
        assertTrue(Files.isRegularFile(outcome.archive().resolve("commands/commands_en.md")), "归档里有改名前的副本");
        assertNewLayout("en");
        assertEquals("Thinking...", thinkingMessage());
    }

    @Test
    @DisplayName("切过语言的安装（两个命令文档并存）：按旧 settings.language 决定哪个文件当时是活跃的")
    void switchedInstallKeepsTheActiveCommandDocument() throws IOException {
        for (String file : List.of("commands/commands_en.md", "language_en.yml", "skills/bukkit/BukkitStatsSkill_en.yml")) {
            copy(file);
        }
        install230(false);
        write("commands/commands_en.md", fixture("commands/commands_en.md") + CUSTOM_COMMAND);

        prepare("zh");

        assertEquals(fixture("commands/commands.md"), read("commands/commands.md"), "旧语言为中文时 commands.md 保留");
        assertFalse(Files.exists(dataFolder.resolve("commands/commands_en.md")), "非活跃的英文副本归档后删除");
        assertNewLayout("zh");

        dataFolder = Files.createDirectories(temp.resolve("switched-en"));
        install230(false);
        for (String file : List.of("commands/commands_en.md", "language_en.yml", "skills/bukkit/BukkitStatsSkill_en.yml")) {
            copy(file);
        }
        setLanguage("en");
        String customEnglish = fixture("commands/commands_en.md") + CUSTOM_COMMAND;
        write("commands/commands_en.md", customEnglish);

        prepare("en");

        assertEquals(customEnglish, read("commands/commands.md"), "旧语言为英文时英文副本成为 commands.md");
        assertNotEquals(fixture("commands/commands.md"), read("commands/commands.md"));
        assertTrue(Files.isRegularFile(dataFolder.resolve(ConfigArchiver.ROOT).resolve(archives().get(0)).resolve("commands/commands.md")), "原中文文件归档后删除");
        assertNewLayout("en");
    }

    @Test
    @DisplayName("第三方技能配置、未知顶层文件、命令文档自定义段原地保留；归档里有副本")
    void userContentStaysInPlace() throws IOException {
        install230(false);
        write("skills/myplugin/MySkill.yml", "description: 第三方技能\n");
        write("my-notes.yml", "note: 服主自己的文件\n");
        write("custom.json", "{\"a\":1}");
        String customCommands = fixture("commands/commands.md") + CUSTOM_COMMAND;
        write("commands/commands.md", customCommands);

        ConfigSchemaMigration.Outcome outcome = prepare("zh");

        assertEquals("description: 第三方技能\n", read("skills/myplugin/MySkill.yml"));
        assertEquals("note: 服主自己的文件\n", read("my-notes.yml"));
        assertEquals("{\"a\":1}", read("custom.json"));
        assertEquals(customCommands, read("commands/commands.md"));
        assertTrue(Files.isRegularFile(outcome.archive().resolve("skills/myplugin/MySkill.yml")));
        assertTrue(Files.isRegularFile(outcome.archive().resolve("my-notes.yml")));
        assertTrue(Files.isDirectory(dataFolder.resolve("skills/myplugin")), "第三方目录保留");
    }

    @Test
    @DisplayName("归档后中断（日志 BACKED_UP）：重启跳过归档、续做后续步骤，最终状态与无中断一致，归档恰一份")
    void resumesAfterArchiveStep() throws IOException {
        install230(false);
        ConfigRebuilder.Contribution crash = (from, archive, staging) -> {
            throw new IOException("simulated crash after the archive was committed");
        };
        ConfigSchemaMigration.Outcome first = prepare("zh", crash);

        assertFalse(first.upgraded());
        assertEquals(1, archives().size());
        assertEquals(ConfigRebuildJournal.Phase.BACKED_UP, ConfigRebuildJournal.read(dataFolder).phase());
        assertNull(ConfigSchemaMarker.read(dataFolder), "标记最后才写");
        assertTrue(read("llm.yml").contains("_en:"), "活跃配置仍是旧文件");

        ConfigSchemaMigration.Outcome second = prepare("zh");

        assertTrue(second.upgraded());
        assertTrue(second.archiveReused());
        assertEquals(1, archives().size(), "不产生第二份归档");
        assertNewLayout("zh");
    }

    @Test
    @DisplayName("切换后中断（日志 SWITCHED，活跃目录已是新文件、标记未写）：重跑仍收敛，归档恰一份")
    void resumesAfterSwitchStep() throws IOException {
        install230(false);
        ConfigSchemaMigration.Outcome expected = prepare("zh");
        int archivedFiles;
        try (Stream<Path> files = Files.walk(expected.archive())) {
            archivedFiles = (int) files.filter(Files::isRegularFile).count() - 1;
        }
        ConfigRebuildJournal.write(dataFolder, new ConfigRebuildJournal.Entry(ConfigSchemaMigration.LEGACY_SCHEMA, ConfigSchemaMarker.CURRENT_SCHEMA, expected.archive().getFileName().toString(), archivedFiles, ConfigRebuildJournal.Phase.SWITCHED));
        Files.delete(dataFolder.resolve(ConfigSchemaMarker.FILE_NAME));

        ConfigSchemaMigration.Outcome resumed = prepare("zh");

        assertTrue(resumed.upgraded());
        assertTrue(resumed.archiveReused());
        assertEquals(expected.archive(), resumed.archive());
        assertNewLayout("zh");
    }

    @Test
    @DisplayName("日志引用的归档不完整：中止并保留活跃文件，不生成新归档")
    void incompleteArchiveAborts() throws IOException {
        install230(false);
        Files.createDirectories(dataFolder.resolve(ConfigArchiver.ROOT).resolve("v2-to-v3-20260101-000000"));
        ConfigRebuildJournal.write(dataFolder, new ConfigRebuildJournal.Entry(2, 3, "v2-to-v3-20260101-000000", 40, ConfigRebuildJournal.Phase.BACKED_UP));

        ConfigSchemaMigration.Outcome outcome = prepare("zh");

        assertFalse(outcome.upgraded());
        assertEquals(List.of("v2-to-v3-20260101-000000"), archives());
        assertNull(ConfigSchemaMarker.read(dataFolder));
        assertTrue(read("llm.yml").contains("_en:"), "活跃文件未动");
        assertTrue(Files.exists(dataFolder.resolve("language.yml")));
    }

    @Test
    @DisplayName("标记已是当前版本但重建日志还在（写标记后、删日志前中断）：清掉日志，不改动任何文件")
    void leftoverJournalAfterCompletionIsRemoved() throws IOException {
        install230(false);
        prepare("zh");
        ConfigRebuildJournal.write(dataFolder, new ConfigRebuildJournal.Entry(2, 3, archives().get(0), 1, ConfigRebuildJournal.Phase.SWITCHED));
        String before = read("llm.yml");

        ConfigSchemaMigration.Outcome outcome = prepare("zh");

        assertFalse(outcome.upgraded());
        assertFalse(Files.exists(ConfigRebuildJournal.file(dataFolder)));
        assertEquals(before, read("llm.yml"));
        assertEquals(1, archives().size());
    }

    @Test
    @DisplayName("全新安装旁置旧归档：按安装包语言生成并写标记，旧归档与运行数据原样保留")
    void freshInstallLeavesOldArchivesAlone() throws IOException {
        Path old = Files.createDirectories(dataFolder.resolve(ConfigArchiver.ROOT).resolve("v2-to-v3-20260101-000000"));
        Files.writeString(old.resolve("llm.yml"), "old", StandardCharsets.UTF_8);
        Files.createDirectories(dataFolder.resolve("data"));
        Files.writeString(dataFolder.resolve("data/kilacraft.mv.db"), "db", StandardCharsets.UTF_8);

        ConfigSchemaMigration.Outcome outcome = prepare("en");

        assertFalse(outcome.upgraded());
        assertEquals(List.of("v2-to-v3-20260101-000000"), archives());
        assertEquals("old", Files.readString(old.resolve("llm.yml"), StandardCharsets.UTF_8));
        assertEquals("Thinking...", thinkingMessage());
        assertEquals("en", ConfigSchemaMarker.read(dataFolder).language());
        assertEquals("db", read("data/kilacraft.mv.db"));
    }

    @Test
    @DisplayName("残缺旧安装（只有 config.yml）视为需要升级，不因缺文件崩溃")
    void partialOldInstallIsUpgraded() throws IOException {
        copy("config.yml");
        setLanguage("zh");

        ConfigSchemaMigration.Outcome outcome = prepare("zh");

        assertTrue(outcome.upgraded());
        List<String> archived;
        try (Stream<Path> files = Files.walk(outcome.archive())) {
            archived = files.filter(Files::isRegularFile).map(path -> outcome.archive().relativize(path).toString()).sorted().toList();
        }
        assertEquals(List.of("README.txt", "config.yml"), archived);
        assertNewLayout("zh");
    }

    @Test
    @DisplayName("标记版本更高（降级）：只告警，不改动任何文件；标记版本更低：按标记的版本号归档")
    void newerMarkerIsRespectedAndOlderMarkerIsUpgraded() throws IOException {
        install230(false);
        ConfigSchemaMarker.write(dataFolder, new ConfigSchemaMarker.Marker(ConfigSchemaMarker.CURRENT_SCHEMA + 1, "9.9.9", "zh", "t"));
        String old = read("llm.yml");

        assertFalse(prepare("zh").upgraded());

        assertEquals(old, read("llm.yml"));
        assertEquals(ConfigSchemaMarker.CURRENT_SCHEMA + 1, ConfigSchemaMarker.read(dataFolder).schema());
        assertEquals(List.of(), archives());

        ConfigSchemaMarker.write(dataFolder, new ConfigSchemaMarker.Marker(1, "1.0.0", "zh", "t"));
        ConfigSchemaMigration.Outcome outcome = prepare("zh");

        assertTrue(outcome.upgraded());
        assertTrue(outcome.archive().getFileName().toString().startsWith("v1-to-v3-"));
    }

    @Test
    @DisplayName("升级时顺带清掉上次崩溃留下的半截归档目录与临时文件")
    void leftoversAreCleaned() throws IOException {
        install230(false);
        Path half = Files.createDirectories(dataFolder.resolve(ConfigArchiver.ROOT).resolve(".archiving-123"));
        Files.writeString(half.resolve("config.yml"), "half", StandardCharsets.UTF_8);
        write("config.yml.1234567890.tmp", "half");
        write("commands/commands.md.1234567890.tmp", "half");

        prepare("zh");

        assertFalse(Files.exists(half));
        assertFalse(Files.exists(dataFolder.resolve("config.yml.1234567890.tmp")));
        assertFalse(Files.exists(dataFolder.resolve("commands/commands.md.1234567890.tmp")));
    }

    @Test
    @DisplayName("标记为当前版本时只补缺失文件，语言取标记记录的生成语言，已有文件不动，不归档")
    void currentMarkerFillsMissingFilesInMarkerLanguage() throws IOException {
        ConfigSchemaMarker.write(dataFolder, new ConfigSchemaMarker.Marker(ConfigSchemaMarker.CURRENT_SCHEMA, "3.0.0", "en", "t"));
        Files.writeString(dataFolder.resolve("llm.yml"), "value: 服主改过\n");

        ConfigSchemaMigration.Outcome outcome = prepare("zh");

        assertFalse(outcome.upgraded());
        assertEquals("value: 服主改过\n", read("llm.yml"));
        assertEquals("Thinking...", thinkingMessage());
        assertEquals("3.0.0", ConfigSchemaMarker.read(dataFolder).plugin(), "补齐不改写已有标记");
        assertEquals(List.of(), archives());
    }

    @Test
    @DisplayName("标记为当前版本但功能配置全部缺失（换语言时删除了文件）：按安装包默认语言重新生成，标记的生成语言随之改写，不归档")
    void currentMarkerWithoutFunctionalConfigRegeneratesInPackageLanguage() throws IOException {
        ConfigSchemaMarker.write(dataFolder, new ConfigSchemaMarker.Marker(ConfigSchemaMarker.CURRENT_SCHEMA, "3.0.0", "zh", "t"));

        ConfigSchemaMigration.Outcome outcome = prepare("en");

        assertFalse(outcome.upgraded());
        assertEquals("Thinking...", thinkingMessage(), "按当前安装包的语言重新生成，而不是标记里的旧语言");
        assertEquals("en", ConfigSchemaMarker.read(dataFolder).language(), "标记的生成语言改写为新语言");
        assertEquals(List.of(), archives());
        for (String file : FunctionalConfigFiles.FILES) {
            assertTrue(Files.isRegularFile(dataFolder.resolve(file)), file + " 应已生成");
        }
    }

    @Test
    @DisplayName("staging 阶段失败（贡献组件抛异常）：活跃配置不变，日志停在 BACKED_UP，下次可续做")
    void failureBeforeSwitchKeepsTheActiveTree() throws IOException {
        install230(false);
        ConfigRebuilder.Contribution broken = (from, archive, staging) -> {
            throw new IllegalStateException("simulated staging failure");
        };

        ConfigSchemaMigration.Outcome outcome = prepare("zh", broken);

        assertFalse(outcome.upgraded());
        assertNull(ConfigSchemaMarker.read(dataFolder));
        assertEquals(ConfigRebuildJournal.Phase.BACKED_UP, ConfigRebuildJournal.read(dataFolder).phase());
        assertTrue(Files.exists(dataFolder.resolve("language.yml")));
        assertTrue(Files.exists(dataFolder.resolve("skills/bukkit/BukkitStatsSkill.yml")));
    }

    @Test
    @DisplayName("staging 校验失败（贡献组件删掉了一个生成文件）：活跃配置仍是 2.3.0 的文件，日志停在 BACKED_UP，归档恰一份")
    void stagingVerificationFailureKeepsTheActiveTree() throws IOException {
        install230(false);
        ConfigRebuilder.Contribution saboteur = (from, archive, staging) -> {
            Files.delete(staging.resolve("llm.yml"));
            return List.of();
        };

        ConfigSchemaMigration.Outcome outcome = prepare("zh", saboteur);

        assertFalse(outcome.upgraded());
        assertNull(ConfigSchemaMarker.read(dataFolder));
        assertEquals(ConfigRebuildJournal.Phase.BACKED_UP, ConfigRebuildJournal.read(dataFolder).phase());
        assertTrue(Files.readString(dataFolder.resolve("llm.yml"), StandardCharsets.UTF_8).contains("_en"), "活跃目录未被改动");
        assertEquals(1, archives().size());
    }

    @Test
    @DisplayName("连续两次在 staging 阶段中断、第三次完成：沿用第一次的归档，最终状态与无中断一致，归档恰一份")
    void convergesAfterRepeatedInterruption() throws IOException {
        install230(false);
        int[] runs = {0};
        ConfigRebuilder.Contribution flaky = (from, archive, staging) -> {
            if (runs[0]++ < 2) {
                throw new IllegalStateException("simulated crash #" + runs[0]);
            }
            return List.of();
        };

        ConfigSchemaMigration.Outcome first = prepare("zh", flaky);
        ConfigSchemaMigration.Outcome second = prepare("zh", flaky);
        ConfigSchemaMigration.Outcome third = prepare("zh", flaky);

        assertFalse(first.upgraded());
        assertFalse(second.upgraded());
        assertTrue(third.upgraded());
        assertTrue(third.archiveReused());
        assertEquals(1, archives().size(), "归档恰一份");
        assertNewLayout("zh");
        assertEquals(fixture("llm.yml"), Files.readString(third.archive().resolve("llm.yml"), StandardCharsets.UTF_8), "归档仍是升级前的旧文件");
    }

    @Test
    @DisplayName("贡献组件从归档读取并往 staging 写文件，其说明行进入启动提示")
    void contributionsFeedStagingAndTheReport() throws IOException {
        install230(false);
        ConfigRebuilder.Contribution contribution = (from, archive, staging) -> {
            String oldPrompt = Files.readString(archive.resolve("personalities.yml"), StandardCharsets.UTF_8);
            Files.writeString(staging.resolve("personalities.yml"), "personalities:\n  狐狸:\n    name: 狐狸\n    prompt: " + (oldPrompt.isEmpty() ? "?" : "保留\n"));
            return List.of("保留了自定义人格: 狐狸");
        };

        ConfigSchemaMigration.Outcome outcome = prepare("zh", contribution);

        assertTrue(outcome.upgraded());
        assertEquals(List.of("保留了自定义人格: 狐狸"), outcome.notes());
        assertTrue(Files.readString(dataFolder.resolve("personalities.yml"), StandardCharsets.UTF_8).contains("prompt: 保留"));
    }

    @Test
    @DisplayName("逃生配置回填接在重建之后：改过的 api_key 与数据库密码从归档写进新生成的配置，归档里的旧文件原样，提示只列路径")
    void carryOverRunsInsideTheUpgrade() throws IOException {
        install230(false);
        write("llm.yml", fixture("llm.yml").replaceAll("(?m)^(\\s*)api_key:.*$", "$1api_key: \"sk-e2e-secret\""));
        write("database.yml", fixture("database.yml").replaceAll("(?m)^(\\s*)password:.*$", "$1password: \"e2e-pw\""));

        ConfigSchemaMigration.Outcome outcome = prepare("zh", new CarryOver(getClass().getClassLoader()));

        assertTrue(outcome.upgraded());
        assertNewLayout("zh");
        YamlConfiguration llm = YamlConfiguration.loadConfiguration(dataFolder.resolve("llm.yml").toFile());
        assertEquals("sk-e2e-secret", llm.getString("llm.api_key"), "改过的 api_key 回填进新生成的 llm.yml");
        assertEquals("e2e-pw", YamlConfiguration.loadConfiguration(dataFolder.resolve("database.yml").toFile()).getString("mysql.password"));
        assertEquals(fixture("llm.yml").replace("your-api-key", "sk-e2e-secret"), Files.readString(outcome.archive().resolve("llm.yml"), StandardCharsets.UTF_8), "归档是旧文件的完整副本");
        String report = String.join("\n", outcome.notes());
        assertTrue(report.contains("已自动保留"), report);
        assertTrue(report.contains("llm.yml: llm.api_url, llm.api_key, llm.model"), report);
        assertFalse(report.contains("sk-e2e-secret") || report.contains("e2e-pw"), "启动提示不得出现密钥或密码的值: " + report);
    }

    @Test
    @DisplayName("人格转换器接在重建之后：英文服 2.3.0 的自定义人格写进新的稀疏 personalities.yml，旧的两个语言文件归档后清除")
    void personalityConverterRunsInsideTheUpgrade() throws IOException {
        install230(true);
        write("personalities_en.yml", fixture("personalities_en.yml").replace("\r\n", "\n") + "\nFox: |\n  You are a fox living in the taiga.\n");

        ConfigSchemaMigration.Outcome outcome = prepare("en", new PersonalityConverter(getClass().getClassLoader()));

        assertTrue(outcome.upgraded());
        assertNewLayout("en");
        String converted = read("personalities.yml");
        assertTrue(converted.contains("Fox:"), converted);
        assertFalse(Files.exists(dataFolder.resolve("personalities_en.yml")), "旧的语言副本应被清除");
        assertTrue(Files.isRegularFile(outcome.archive().resolve("personalities_en.yml")), "归档里有旧文件");
        assertTrue(String.join("\n", outcome.notes()).contains("自定义人格 1 个（Fox）"));
    }

    @Test
    @DisplayName("同结构强制重新生成（服主删掉标记）：功能配置按安装包语言重新生成并回填连接设置；稀疏覆盖、技能覆盖与 commands.md 自定义段原样保留")
    void forcedRegenerationKeepsSparseOverlays() throws IOException {
        assertFalse(prepare("zh").upgraded());
        write("llm.yml", read("llm.yml").replaceAll("(?m)^(\\s*)api_key:.*$", "$1api_key: \"sk-keep-me\"") + "owner_note: 服主自己加的键\n");
        String personalities = "personalities:\n  狐狸:\n    name: 狐狸\n    prompt: |\n      你是一只狐狸。\n";
        String language = "commands:\n  reload-success: \"§a自定义文案\"\n";
        String skill = "hints:\n  - 自定义提示\n";
        write("personalities.yml", personalities);
        write("language.yml", language);
        write("skills/bukkit/BukkitStatsSkill.yml", skill);
        write("commands/commands.md", fixture("commands/commands.md") + CUSTOM_COMMAND);
        Files.delete(dataFolder.resolve(ConfigSchemaMarker.FILE_NAME));

        ConfigSchemaMigration.Outcome outcome = prepare("zh", new CarryOver(getClass().getClassLoader()));

        assertTrue(outcome.upgraded());
        assertTrue(outcome.regenerated());
        assertTrue(outcome.archive().getFileName().toString().startsWith("v3-to-v3-"), outcome.archive().toString());
        assertFalse(read("llm.yml").contains("owner_note"), "功能配置按出厂结构重新生成");
        assertEquals("sk-keep-me", YamlConfiguration.loadConfiguration(dataFolder.resolve("llm.yml").toFile()).getString("llm.api_key"), "连接设置从归档回填");
        assertEquals(personalities, read("personalities.yml"), "人格稀疏覆盖不动，也不被当成 2.x 文件转换");
        assertEquals(language, read("language.yml"));
        assertEquals(skill, read("skills/bukkit/BukkitStatsSkill.yml"));
        assertTrue(read("commands/commands.md").contains("## home"), "命令文档自定义段保留");
        assertEquals(ConfigSchemaMarker.CURRENT_SCHEMA, ConfigSchemaMarker.read(dataFolder).schema());
        assertEquals("zh", ConfigSchemaMarker.read(dataFolder).language());
        assertFalse(Files.exists(ConfigRebuildJournal.file(dataFolder)));
        assertEquals(1, archives().size());
    }

    @Test
    @DisplayName("没有标记时按功能配置有没有内嵌 _en 字段区分布局：旧版安装照常清除语言类副本；功能配置读不出来的按当前布局处理，不清除")
    void markerLessTreeIsClassifiedByInlineLanguageFields() throws IOException {
        copy("config.yml");
        write("language.yml", "commands:\n  reload-success: 旧版生成的整份副本\n");

        ConfigSchemaMigration.Outcome legacy = prepare("zh");

        assertTrue(legacy.upgraded());
        assertFalse(legacy.regenerated());
        assertTrue(legacy.archive().getFileName().toString().startsWith("v2-to-v3-"), legacy.archive().toString());
        assertFalse(Files.exists(dataFolder.resolve("language.yml")), "旧版生成的语言副本被清除");

        write("language.yml", "commands:\n  reload-success: \"§a自定义文案\"\n");
        write("llm.yml", "llm: [unclosed");
        Files.delete(dataFolder.resolve(ConfigSchemaMarker.FILE_NAME));

        ConfigSchemaMigration.Outcome regenerated = prepare("zh");

        assertTrue(regenerated.upgraded());
        assertTrue(regenerated.regenerated());
        assertEquals("commands:\n  reload-success: \"§a自定义文案\"\n", read("language.yml"), "损坏的功能配置不改变布局判断，稀疏覆盖保留");
        assertEquals("your-api-key", YamlConfiguration.loadConfiguration(dataFolder.resolve("llm.yml").toFile()).getString("llm.api_key"), "损坏的文件被重新生成");
    }

    @Test
    @DisplayName("布局判断：功能配置全部无法解析时按当前布局处理")
    void unreadableFunctionalConfigsAreNotTakenForALegacyLayout() throws IOException {
        write("web.yml", "web: [unclosed");

        assertFalse(ConfigRebuilder.isLegacyLayout(dataFolder));

        copy("config.yml");
        assertTrue(ConfigRebuilder.isLegacyLayout(dataFolder), "config.yml 带 thinking_message_en 之类的内嵌字段");
    }

    @Test
    @DisplayName("标记文件存在但内容无法解析：告警后按不存在处理，稀疏覆盖保留，标记被改写为有效内容")
    void unreadableMarkerIsTreatedAsMissing() throws IOException {
        prepare("zh");
        String personalities = "personalities:\n  狐狸:\n    name: 狐狸\n    prompt: |\n      你是一只狐狸。\n";
        write("personalities.yml", personalities);
        write(ConfigSchemaMarker.FILE_NAME, "schema=abc\n");

        ConfigSchemaMigration.Outcome outcome = prepare("zh");

        assertTrue(outcome.upgraded() && outcome.regenerated(), "功能配置已是当前布局：走重新生成");
        assertEquals(ConfigSchemaMarker.CURRENT_SCHEMA, ConfigSchemaMarker.read(dataFolder).schema());
        assertEquals(personalities, read("personalities.yml"));
    }
}
