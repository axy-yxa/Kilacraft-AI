package com.zm.kilacraftAI.config;

import com.zm.kilacraftAI.common.util.ConfigResourceUtil;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.i18n.I18nService;
import com.zm.kilacraftAI.i18n.LanguageProfile;
import com.zm.kilacraftAI.i18n.LanguageRegistry;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 配置重建：schema 升级时把数据目录的配置树换成新 schema 的生成结果。
 *
 * <p>步骤：归档 → 写重建日志 → 从归档生成 staging（功能配置 + 各项回填）→ 校验 → 按清除规则清掉活跃目录里的
 * 生成类文件、给命令文档改名 → 移入 → 写标记 → 删日志。归档与清除分开定义：清除只针对插件生成的文件，
 * 第三方技能配置、未知文件、命令文档的自定义段原地保留。旧配置一律从归档读取而不是从活跃目录读取，
 * 所以每一步都是覆盖而不是追加——中途崩溃后重跑，结果与没有中断时一致。</p>
 *
 * <p>续做由 {@link ConfigRebuildJournal} 驱动：日志在就跳过归档（避免把半完成的新文件当成旧版本再归档一次、
 * 挤掉有效的旧归档）；日志引用的归档不完整则中止，此时活跃文件未被改动。</p>
 *
 * <p>清除与改名的范围取决于旧 schema：{@value ConfigSchemaMarker#OVERLAY_SCHEMA} 之前，{@code language.yml}、
 * {@code intent_prompts.yml}、{@code personalities.yml} 与 {@code skills/} 下的内置技能配置是插件落盘的整份副本，
 * 留着会把新默认全部遮蔽，所以连同 {@code i18n/} 与 {@code commands_<语言>.md} 一起清掉；从该版本起，数据目录里
 * 这些路径上的文件只会是服主手写的稀疏覆盖，属于用户内容，重新生成功能配置时原地保留。
 * 没有标记时由 {@link #isLegacyLayout} 判断属于哪种：旧版生成的功能配置带内嵌的 {@code _en} 字段。</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-21
 */
final class ConfigRebuilder {

    /**
     * staging 目录名（归档目录下）
     */
    static final String STAGING = ".staging";
    /**
     * 没有标记文件的旧安装所属的 schema 版本
     */
    static final int LEGACY_SCHEMA = 2;
    private static final String LOG_MODULE = "配置升级";
    private static final Pattern LANGUAGE_FILE = Pattern.compile("(language|intent_prompts|personalities)[^/]*\\.yml");
    private static final Pattern TEMP_FILE = Pattern.compile("\\.tmp$");

    /**
     * staging 的组成部分：从归档里的旧配置读取，往 staging 写文件，返回要写进启动提示的说明行
     *
     * @param fromSchema 旧 schema 版本（跨版本回填按它选择规格）
     */
    interface Contribution {
        List<String> apply(int fromSchema, Path archive, Path staging) throws IOException;
    }

    /**
     * @param fromSchema          旧 schema 版本；等于当前版本表示同一结构内重新生成功能配置
     * @param archive             归档目录
     * @param reusedArchive       是否沿用了上次中断时留下的归档
     * @param removedGeneratedFiles 从活跃目录清除的生成类文件数
     * @param notes               各回填组件给出的说明行
     */
    record Outcome(int fromSchema, Path archive, boolean reusedArchive, int removedGeneratedFiles, List<String> notes) {
        boolean regenerated() {
            return fromSchema == ConfigSchemaMarker.CURRENT_SCHEMA;
        }
    }

    private final ClassLoader loader;
    private final Path dataFolder;
    private final String pluginVersion;
    private final ConfigArchiver archiver;

    ConfigRebuilder(ClassLoader loader, Path dataFolder, String pluginVersion) {
        this.loader = loader;
        this.dataFolder = dataFolder;
        this.pluginVersion = pluginVersion;
        this.archiver = new ConfigArchiver(dataFolder);
    }

    Outcome upgrade(int fromSchema, String oldPluginVersion, List<Contribution> contributions) throws IOException {
        Path root = Files.createDirectories(dataFolder.resolve(ConfigArchiver.ROOT)).toAbsolutePath().normalize();
        cleanLeftovers(root);

        ConfigRebuildJournal.Entry journal = ConfigRebuildJournal.read(dataFolder);
        Path archive;
        boolean reused;
        if (journal != null) {
            PluginLoggerUtil.info(LOG_MODULE, "检测到上次未完成的配置升级，继续执行");
            archive = root.resolve(journal.backupDirectory());
            if (!isArchiveComplete(archive, journal.backupFiles())) {
                PluginLoggerUtil.error(LOG_MODULE, I18nService.tr("重建日志引用的归档不完整，已中止升级，活跃配置未被改动: {}"), archive);
                throw new IOException("incomplete archive: " + archive);
            }
            reused = true;
            PluginLoggerUtil.info(LOG_MODULE, "复用已有归档，未重新备份: {}", archive);
        } else {
            archive = archiver.archive(fromSchema, ConfigSchemaMarker.CURRENT_SCHEMA, oldPluginVersion);
            journal = new ConfigRebuildJournal.Entry(fromSchema, ConfigSchemaMarker.CURRENT_SCHEMA, archive.getFileName().toString(), (int) countFiles(archive) - 1, ConfigRebuildJournal.Phase.BACKED_UP);
            ConfigRebuildJournal.write(dataFolder, journal);
            reused = false;
        }

        Path staging = root.resolve(STAGING);
        ConfigArchiver.deleteRecursively(staging);
        Files.createDirectories(staging);
        new FunctionalConfigFiles(loader).generate(staging, LanguageRegistry.current(), false);
        List<String> notes = new ArrayList<>();
        for (Contribution contribution : contributions) {
            notes.addAll(contribution.apply(journal.from(), archive, staging));
        }
        verifyStaging(staging);
        ConfigRebuildJournal.write(dataFolder, journal.at(ConfigRebuildJournal.Phase.STAGED));

        boolean legacyLayout = journal.from() < ConfigSchemaMarker.OVERLAY_SCHEMA;
        int removed = clearGeneratedFiles(legacyLayout);
        if (legacyLayout) {
            renameCommandDocument(archive);
        }
        moveIn(staging);
        ConfigRebuildJournal.write(dataFolder, journal.at(ConfigRebuildJournal.Phase.SWITCHED));

        ConfigSchemaMarker.write(dataFolder, new ConfigSchemaMarker.Marker(ConfigSchemaMarker.CURRENT_SCHEMA, pluginVersion, LanguageRegistry.current().code(), OffsetDateTime.now().toString()));
        ConfigRebuildJournal.delete(dataFolder);
        ConfigArchiver.deleteRecursively(staging);
        return new Outcome(journal.from(), archive, reused, removed, List.copyOf(notes));
    }

    /**
     * 没有标记时判断数据目录是不是旧版布局：旧版生成的功能配置带内嵌的 {@code _en} 字段（译文写在字段里），
     * 当前布局的译文都在 JAR 的 catalog 里、文件中不再有。只要有一份功能配置出现这种字段就是旧版安装；
     * 无法解析的文件跳过，全部文件都解析不了时按当前布局处理（宁可留下一份可疑的覆盖，也不清除可能是服主手写的内容）
     */
    static boolean isLegacyLayout(Path dataFolder) {
        for (String file : FunctionalConfigFiles.FILES) {
            Path path = dataFolder.resolve(file);
            if (Files.isRegularFile(path)) {
                try (InputStream in = Files.newInputStream(path)) {
                    if (hasInlineLanguageField(new Yaml().load(in))) {
                        return true;
                    }
                } catch (IOException | RuntimeException e) {
                    PluginLoggerUtil.warn(LOG_MODULE, I18nService.tr("判断配置布局时无法读取 {}，按当前布局处理"), file);
                }
            }
        }
        return false;
    }

    private static boolean hasInlineLanguageField(Object node) {
        if (node instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (String.valueOf(entry.getKey()).endsWith(LanguageProfile.LEGACY_INLINE_TRANSLATION_SUFFIX) || hasInlineLanguageField(entry.getValue())) {
                    return true;
                }
            }
        } else if (node instanceof List<?> list) {
            for (Object item : list) {
                if (hasInlineLanguageField(item)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 启动时清掉上次崩溃留下的半截归档、staging 目录与临时文件
     */
    void cleanLeftovers(Path root) throws IOException {
        try (Stream<Path> entries = Files.list(root)) {
            for (Path entry : entries.toList()) {
                String name = entry.getFileName().toString();
                if (Files.isDirectory(entry) && (name.startsWith(".archiving-") || name.startsWith(STAGING))) {
                    ConfigArchiver.deleteRecursively(entry);
                    PluginLoggerUtil.info(LOG_MODULE, "已清理残留的临时目录: {}", entry.getFileName());
                } else if (Files.isRegularFile(entry) && TEMP_FILE.matcher(name).find()) {
                    Files.deleteIfExists(entry);
                }
            }
        }
        try (Stream<Path> top = Files.list(dataFolder)) {
            for (Path file : top.filter(Files::isRegularFile).toList()) {
                String name = file.getFileName().toString();
                if (TEMP_FILE.matcher(name).find() && FunctionalConfigFiles.FILES.stream().anyMatch(name::startsWith)) {
                    Files.deleteIfExists(file);
                }
            }
        }
        Path commands = dataFolder.resolve("commands");
        if (Files.isDirectory(commands)) {
            try (Stream<Path> files = Files.list(commands)) {
                for (Path file : files.filter(Files::isRegularFile).filter(path -> path.getFileName().toString().startsWith("commands.md") && TEMP_FILE.matcher(path.getFileName().toString()).find()).toList()) {
                    Files.deleteIfExists(file);
                }
            }
        }
    }

    private static boolean isArchiveComplete(Path archive, int expectedFiles) throws IOException {
        return Files.isDirectory(archive) && countFiles(archive) == expectedFiles + 1;
    }

    private static long countFiles(Path directory) throws IOException {
        try (Stream<Path> files = Files.walk(directory)) {
            return files.filter(Files::isRegularFile).count();
        }
    }

    /**
     * staging 的每个功能配置都必须存在且可解析
     */
    private static void verifyStaging(Path staging) throws IOException {
        for (String file : FunctionalConfigFiles.FILES) {
            Path path = staging.resolve(file);
            if (!Files.isRegularFile(path)) {
                throw new IOException("staging 缺少文件: " + file);
            }
            try (InputStream in = Files.newInputStream(path)) {
                if (!(new Yaml().load(in) instanceof Map<?, ?>)) {
                    throw new IOException("staging 文件顶层不是映射: " + file);
                }
            } catch (RuntimeException e) {
                throw new IOException("staging 文件无法解析: " + file, e);
            }
        }
    }

    /**
     * 按清除规则删除活跃目录里的生成类文件；返回删除的文件数。功能配置总会被新文件替换；
     * 旧版布局下还要清掉插件落盘的语言类副本、内置技能配置副本与遗留的 {@code i18n/}，当前布局下这些路径是服主的稀疏覆盖，不动
     */
    int clearGeneratedFiles(boolean legacyLayout) throws IOException {
        int removed = 0;
        for (String file : FunctionalConfigFiles.FILES) {
            removed += Files.deleteIfExists(dataFolder.resolve(file)) ? 1 : 0;
        }
        if (!legacyLayout) {
            return removed;
        }
        try (Stream<Path> top = Files.list(dataFolder)) {
            for (Path file : top.filter(Files::isRegularFile).toList()) {
                if (LANGUAGE_FILE.matcher(file.getFileName().toString()).matches()) {
                    removed += Files.deleteIfExists(file) ? 1 : 0;
                }
            }
        }
        removed += clearGeneratedSkillFiles();
        Path legacyI18n = dataFolder.resolve("i18n");
        if (Files.isDirectory(legacyI18n)) {
            removed += (int) countFiles(legacyI18n);
            ConfigArchiver.deleteRecursively(legacyI18n);
        }
        return removed;
    }

    /**
     * 数据目录 {@code skills/} 下凡 JAR 有同名资源（或去掉语言后缀后 JAR 有同名资源，即旧版英文服的副本）的文件都是插件生成的；
     * JAR 没有的属于第三方技能，原地保留。清完后删掉空目录，全新升级不留空的 skills/ 目录
     */
    private int clearGeneratedSkillFiles() throws IOException {
        Path skills = dataFolder.resolve("skills");
        if (!Files.isDirectory(skills)) {
            return 0;
        }
        int removed = 0;
        List<Path> candidates;
        try (Stream<Path> files = Files.walk(skills)) {
            candidates = files.filter(Files::isRegularFile).filter(path -> path.getFileName().toString().endsWith(".yml")).toList();
        }
        for (Path file : candidates) {
            String relative = dataFolder.relativize(file).toString().replace('\\', '/');
            if (isGeneratedSkillFile(relative)) {
                Files.deleteIfExists(file);
                removed++;
            }
        }
        try (Stream<Path> dirs = Files.walk(skills)) {
            for (Path dir : dirs.filter(Files::isDirectory).sorted(java.util.Comparator.reverseOrder()).toList()) {
                try (Stream<Path> left = Files.list(dir)) {
                    if (left.findAny().isEmpty()) {
                        Files.deleteIfExists(dir);
                    }
                }
            }
        }
        return removed;
    }

    private boolean isGeneratedSkillFile(String relative) {
        if (ConfigResourceUtil.hasResource(loader, relative)) {
            return true;
        }
        String name = relative.substring(relative.lastIndexOf('/') + 1);
        int dot = name.lastIndexOf('.');
        for (String code : LanguageRegistry.codes()) {
            String suffix = "_" + code + ".";
            if (name.substring(0, dot + 1).endsWith(suffix)) {
                return ConfigResourceUtil.hasResource(loader, relative.replace(name, name.replace(suffix, ".")));
            }
        }
        return false;
    }

    /**
     * 命令文档单文件化：旧安装按旧 {@code settings.language} 决定哪个文件当时是活跃的。
     * 旧语言为中文时 {@code commands.md} 即活跃文件，其他语言的副本归档后删除；
     * 否则把 {@code commands_<旧语言>.md} 改名为 {@code commands.md}（原 {@code commands.md} 已归档，删除）。
     * 自定义段随文件保留，之后由命令文档同步器对齐内置段
     */
    private void renameCommandDocument(Path archive) throws IOException {
        Path commands = dataFolder.resolve("commands");
        if (!Files.isDirectory(commands)) {
            return;
        }
        String oldLanguage = oldLanguage(archive);
        Path flat = commands.resolve("commands.md");
        for (String code : LanguageRegistry.codes()) {
            if (LanguageRegistry.of(code).sourceLanguage() || code.equals(oldLanguage)) {
                continue;
            }
            Files.deleteIfExists(commands.resolve("commands_" + code + ".md"));
        }
        if (LanguageRegistry.defaultCode().equals(oldLanguage)) {
            return;
        }
        Path localized = commands.resolve("commands_" + oldLanguage + ".md");
        if (Files.isRegularFile(localized)) {
            Files.deleteIfExists(flat);
            Files.move(localized, flat);
            PluginLoggerUtil.info(LOG_MODULE, "命令文档已按旧语言设置 {} 改名为 commands.md", oldLanguage);
        }
    }

    /**
     * 旧安装的 {@code settings.language}，只用于判断哪个文件当时是活跃的；旧配置缺失或没有该字段时按中文
     */
    static String oldLanguage(Path archive) {
        Path oldConfig = archive.resolve("config.yml");
        if (!Files.isRegularFile(oldConfig)) {
            return LanguageRegistry.defaultCode();
        }
        try (InputStream in = Files.newInputStream(oldConfig)) {
            Object loaded = new Yaml().load(in);
            if (loaded instanceof Map<?, ?> map && map.get("settings") instanceof Map<?, ?> settings && settings.get("language") != null) {
                return String.valueOf(settings.get("language")).trim().toLowerCase(java.util.Locale.ROOT);
            }
        } catch (Exception e) {
            PluginLoggerUtil.warn(LOG_MODULE, I18nService.tr("读取旧配置的语言设置失败，按 {} 处理: {}"), LanguageRegistry.defaultCode(), oldConfig);
        }
        return LanguageRegistry.defaultCode();
    }

    private void moveIn(Path staging) throws IOException {
        List<Path> files;
        try (Stream<Path> walk = Files.walk(staging)) {
            files = walk.filter(Files::isRegularFile).toList();
        }
        for (Path file : files) {
            Path target = dataFolder.resolve(staging.relativize(file));
            Files.createDirectories(target.getParent());
            Files.move(file, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
