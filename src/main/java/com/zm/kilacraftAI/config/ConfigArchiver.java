package com.zm.kilacraftAI.config;

import com.zm.kilacraftAI.KilacraftAI;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * 配置树归档器：schema 升级前把数据目录的配置整树拷贝到 {@code config-backups/v<from>-to-v<to>-<时间戳>/}。
 *
 * <p>归档与清除是两件事——归档是为了能找回，所以范围取宽：功能配置、语言/意图/人格配置、{@code skills/} 下
 * 全部文件（含第三方）、{@code commands/} 整目录、数据目录遗留的 {@code i18n/}、来源不明的顶层 yml / yaml / json。
 * 运行数据、日志、AI 文件编辑备份与归档目录本身不进归档。{@code config-backups/} 与 {@code backups/} 是两个目录：
 * 后者由 {@code BackupRetentionTask} 按组保留 10 份并按天清理，归档放进去会在首次日清理时被删到只剩 10 个文件。</p>
 *
 * <p>写入流程：先拷到临时目录，校验文件数量与大小后原子改名为正式目录；任何一步失败都删掉临时目录、
 * 不留半截归档。保留最近 {@value #KEEP} 份，且只在新归档校验成功后才清理更早的。归档可能含 API Key
 * 与数据库密码：日志只输出路径，说明文件提醒不要对外泄露。</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-21
 */
public final class ConfigArchiver {

    /**
     * 归档根目录（数据目录下）
     */
    public static final String ROOT = "config-backups";
    /**
     * 归档目录内的说明文件
     */
    public static final String README = "README.txt";
    /**
     * 保留的归档份数
     */
    static final int KEEP = 2;

    private static final List<String> LANGUAGE_FILE_PREFIXES = List.of("language", "intent_prompts", "personalities");
    private static final List<String> UNKNOWN_SUFFIXES = List.of(".yml", ".yaml", ".json");
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private final Path dataFolder;

    public ConfigArchiver(KilacraftAI plugin) {
        this(plugin.getDataFolder().toPath());
    }

    ConfigArchiver(Path dataFolder) {
        this.dataFolder = dataFolder;
    }

    /**
     * 归档目录的根
     */
    public Path root() {
        return dataFolder.resolve(ROOT);
    }

    /**
     * 归档范围内的数据目录相对路径（以 {@code /} 分隔，已排序）
     */
    public List<String> collectScope() throws IOException {
        List<String> scope = new ArrayList<>();
        try (Stream<Path> top = Files.list(dataFolder)) {
            for (Path file : top.filter(Files::isRegularFile).sorted().toList()) {
                String name = file.getFileName().toString();
                if (name.endsWith(".tmp")) {
                    continue;
                }
                boolean languageFile = LANGUAGE_FILE_PREFIXES.stream().anyMatch(name::startsWith) && name.endsWith(".yml");
                boolean functional = FunctionalConfigFiles.FILES.contains(name);
                boolean unknown = UNKNOWN_SUFFIXES.stream().anyMatch(name::endsWith);
                if (languageFile || functional || unknown) {
                    scope.add(name);
                }
            }
        }
        collectTree("skills", scope);
        collectTree("commands", scope);
        collectTree("i18n", scope);
        return scope.stream().sorted().toList();
    }

    private void collectTree(String directory, List<String> scope) throws IOException {
        Path dir = dataFolder.resolve(directory);
        if (!Files.isDirectory(dir)) {
            return;
        }
        try (Stream<Path> files = Files.walk(dir)) {
            files.filter(Files::isRegularFile).map(path -> dataFolder.relativize(path).toString().replace('\\', '/')).filter(relative -> !relative.endsWith(".tmp")).forEach(scope::add);
        }
    }

    /**
     * 归档当前范围内的全部文件
     *
     * @param fromSchema       旧 schema 版本
     * @param toSchema         新 schema 版本
     * @param oldPluginVersion 写入这批配置的插件版本；旧版数据目录没有记录时传 {@code null}
     * @return 归档目录
     * @throws IOException 拷贝、校验或改名失败；此时不留临时目录，也不产生正式归档
     */
    public Path archive(int fromSchema, int toSchema, String oldPluginVersion) throws IOException {
        return archive(collectScope(), fromSchema, toSchema, oldPluginVersion);
    }

    /**
     * 归档指定的相对路径清单
     */
    Path archive(List<String> scope, int fromSchema, int toSchema, String oldPluginVersion) throws IOException {
        Path root = Files.createDirectories(root()).toAbsolutePath().normalize();
        Path temp = Files.createTempDirectory(root, ".archiving-");
        try {
            for (String relative : scope) {
                Path target = temp.resolve(relative);
                Files.createDirectories(target.getParent());
                Files.copy(dataFolder.resolve(relative), target);
            }
            verify(temp, scope);
            Files.writeString(temp.resolve(README), readme(fromSchema, toSchema, oldPluginVersion, scope.size(), LocalDateTime.now()), StandardCharsets.UTF_8);
            Path formal = uniqueDirectory(root, "v" + fromSchema + "-to-v" + toSchema + "-" + STAMP.format(LocalDateTime.now()));
            Files.move(temp, formal, StandardCopyOption.ATOMIC_MOVE);
            prune(root);
            return formal;
        } catch (IOException | RuntimeException e) {
            deleteRecursively(temp);
            throw e;
        }
    }

    /**
     * 归档内的说明文件：从哪一版升到哪一版、什么时候、有多少文件，以及可能含密钥的提醒
     */
    static String readme(int fromSchema, int toSchema, String oldPluginVersion, int fileCount, LocalDateTime time) {
        return """
                Kilacraft-AI 配置归档 / Configuration archive
                ============================================
                升级前 schema / Schema before the upgrade : v%d
                升级后 schema / Schema after the upgrade  : v%d
                写入这批配置的插件版本 / Written by        : %s
                归档时间 / Archived at                    : %s
                文件数量 / Files                          : %d

                这是 schema 升级前数据目录里配置文件的完整副本，相对路径与数据目录一致。
                需要找回某项设置时，把对应文件（或其中的片段）复制回数据目录的同一位置。
                自动回填只覆盖连接与密钥等少量字段，其余修改需要手动从这里复制。

                This is a complete copy of the configuration files in the data folder before the
                schema upgrade, with the same relative paths. Copy what you need back to the
                same location in the data folder.

                注意：归档可能包含 API Key 与数据库密码，请不要对外泄露这个目录。
                WARNING: the archive may contain API keys and database passwords.
                Do not share this directory.
                """.formatted(fromSchema, toSchema, oldPluginVersion != null ? oldPluginVersion : "unknown / 未知", time, fileCount);
    }

    /**
     * 校验：清单里的每个文件都在、大小与源文件一致，且目录里没有清单外的文件
     */
    private void verify(Path temp, List<String> scope) throws IOException {
        for (String relative : scope) {
            Path copy = temp.resolve(relative);
            if (!Files.isRegularFile(copy) || Files.size(copy) != Files.size(dataFolder.resolve(relative))) {
                throw new IOException("归档校验失败: " + relative);
            }
        }
        long copied;
        try (Stream<Path> files = Files.walk(temp)) {
            copied = files.filter(Files::isRegularFile).count();
        }
        if (copied != scope.size()) {
            throw new IOException("归档校验失败: 文件数量 " + copied + " != " + scope.size());
        }
    }

    /**
     * 归档目录名冲突时追加序号（同一秒内的第二次归档）
     */
    private static Path uniqueDirectory(Path root, String name) {
        Path candidate = root.resolve(name);
        for (int i = 2; Files.exists(candidate); i++) {
            candidate = root.resolve(name + "-" + i);
        }
        return candidate;
    }

    /**
     * 只保留最近 {@value #KEEP} 份归档（按目录名里的时间戳排序）
     */
    void prune(Path root) throws IOException {
        List<Path> archives;
        try (Stream<Path> dirs = Files.list(root)) {
            archives = dirs.filter(Files::isDirectory).map(path -> path.getFileName().toString()).filter(ConfigArchiver::isArchiveName).sorted(Comparator.reverseOrder()).map(root::resolve).toList();
        }
        for (Path stale : archives.subList(Math.min(KEEP, archives.size()), archives.size())) {
            deleteRecursively(stale);
        }
    }

    /**
     * 是否为正式归档的目录名：{@code v<from>-to-v<to>-<时间戳>}
     */
    static boolean isArchiveName(String name) {
        return name.matches("v\\d+-to-v\\d+-\\d{8}-\\d{6}(-\\d+)?");
    }

    static void deleteRecursively(Path directory) throws IOException {
        if (!Files.exists(directory)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(directory)) {
            for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }
}
