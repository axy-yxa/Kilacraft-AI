package com.zm.kilacraftAI.service.fileops;

import com.zm.kilacraftAI.i18n.I18nService;
import org.bukkit.configuration.file.YamlConfiguration;
import org.yaml.snakeyaml.error.YAMLException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

/**
 * 行级 patch 执行器——文件编辑的唯一写入口。
 *
 * <p>行级文本 patch：精确 old→new 替换 + 唯一性校验 + 备份 + 原子写。不做 YamlConfiguration load-modify-save 往返（api-version 1.16
 * 无 comment API 且往返必然重排格式）。确定性校验全在本层（敏感项拦截 / 存在性 / 唯一性 /
 * YAML 语法），LLM 只负责提供 old/new 文本。</p>
 *
 * <p>写安全链：编辑触及敏感项 → 拒绝；含敏感项的文件禁整文件写（读侧已掩码，整文件重写会把
 * 掩码值写回真实文件）；所有 YAML 写前置语法校验（结构防线，无需 schema）；写前备份到
 * {@code backups/<时间戳>/}；临时文件 + move 原子落盘。</p>
 *
 * <p>每次成功写入后经版本史回调登记 {@link WrittenFileRecord}（文件路径/变更类型/备份引用/
 * 行数/diff 摘要）——回调异常被吞，版本史登记不影响写主路径。预览统一走
 * {@link FileDiffCalculator}（上下文行 diff，命令行与 Mod 面板共用同一数据形态）。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-18
 */
public final class FilePatchExecutor {

    /**
     * patch 结果状态——skill 层据此映射 SkillResult 与 NEED_INFO 确认流。
     */
    public enum Status {OK, NOT_FOUND, NOT_UNIQUE, SENSITIVE_REJECTED, YAML_INVALID, ERROR}

    /**
     * patch 结果：status + 面向 LLM/玩家的消息 + dryRun 预览（old/new 行块）。
     */
    public record PatchResult(Status status, String message, String preview, String newContent) {

        static PatchResult ok(String message, String preview, String newContent) {
            return new PatchResult(Status.OK, message, preview, newContent);
        }

        public boolean isSuccess() {
            return status == Status.OK;
        }
    }

    /**
     * 版本史登记载荷（写入成功后回调；skill 层补玩家/技能元数据后入库）。
     */
    public record WrittenFileRecord(String filePath, String changeType, String oldBackupPath, int oldLines,
                                    int newLines, String diffSummary) {
    }

    private static final DateTimeFormatter BACKUP_DIR_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS");
    private static final int DIFF_SUMMARY_MAX_LINES = 30;
    private static final int PREVIEW_MAX_LINES = 100;
    private static final long MAX_CONTENT_BYTES = 1024L * 1024L;
    private static final long MAX_EDIT_FILE_BYTES = 8L * 1024L * 1024L;

    /**
     * 全量读取目标文件（行级编辑 / 整文件覆写对照用），超上限拒绝——大日志只能走
     * file_search + 窗口读取，不整文件进内存。
     */
    private static String readWithinLimit(Path target) throws IOException {
        if (Files.size(target) > MAX_EDIT_FILE_BYTES) {
            throw new FileOpsException(I18nService.tr("目标文件过大（{} MB，上限 {} MB），请用搜索定位后行级编辑", Files.size(target) / 1024 / 1024, MAX_EDIT_FILE_BYTES / 1024 / 1024));
        }
        return Files.readString(target, StandardCharsets.UTF_8);
    }

    private final SandboxedFileAccess sandbox;
    private final SensitiveItemProtector protector;
    private final Path backupRoot;
    private final Path serverRoot;
    private final Consumer<WrittenFileRecord> revisionRecorder;
    private static final Map<Path, ReentrantLock> PATH_LOCKS = new ConcurrentHashMap<>();

    /**
     * 无版本史回调的构造（测试/独立使用）。
     */
    public FilePatchExecutor(SandboxedFileAccess sandbox, SensitiveItemProtector protector, Path backupRoot) {
        this(sandbox, protector, backupRoot, null, null);
    }

    public FilePatchExecutor(SandboxedFileAccess sandbox, SensitiveItemProtector protector, Path backupRoot, Path serverRoot, Consumer<WrittenFileRecord> revisionRecorder) {
        this.sandbox = sandbox;
        this.protector = protector;
        this.backupRoot = backupRoot;
        this.serverRoot = serverRoot;
        this.revisionRecorder = revisionRecorder;
    }

    /**
     * dryRun：执行全部确定性校验并产出 diff 预览，不落盘。用于 NEED_INFO 确认流——
     * 服主看到的就是将写入的（diff 由 Java 侧确定性产出，不依赖 LLM 自律）。
     */
    public PatchResult dryRun(String rawPath, String oldText, String newText) {
        return apply(rawPath, oldText, newText, true);
    }

    /**
     * 执行行级 patch（确认后调用；确认位由 skill 层经 SkillContext.isConfirmed 传递）。
     */
    public PatchResult apply(String rawPath, String oldText, String newText) {
        return apply(rawPath, oldText, newText, false);
    }

    /**
     * 带预览指纹的确认应用；文件在预览后发生任何变化都会拒绝覆盖。
     */
    public PatchResult apply(String rawPath, String oldText, String newText, String expectedFingerprint) {
        return applyWithFingerprint(rawPath, oldText, newText, false, expectedFingerprint);
    }

    private PatchResult apply(String rawPath, String oldText, String newText, boolean dryRun) {
        return applyWithFingerprint(rawPath, oldText, newText, dryRun, null);
    }

    private PatchResult applyWithFingerprint(String rawPath, String oldText, String newText, boolean dryRun, String expectedFingerprint) {
        // 锁键用沙箱解析后的真实路径：相对/绝对写法指向同一文件时共用同一把锁
        Path target;
        try {
            target = sandbox.resolveWrite(rawPath);
        } catch (FileOpsException e) {
            return new PatchResult(Status.ERROR, e.getMessage(), null, null);
        }
        Path lockPath = target.toAbsolutePath().normalize();
        ReentrantLock lock = PATH_LOCKS.computeIfAbsent(lockPath, ignored -> new ReentrantLock());
        lock.lock();
        try {
            if (expectedFingerprint != null) {
                try {
                    if (!expectedFingerprint.equals(FileFingerprint.of(target))) {
                        return new PatchResult(Status.ERROR, I18nService.tr("文件在预览后已发生变化，请重新读取并预览"), null, null);
                    }
                } catch (IOException e) {
                    return new PatchResult(Status.ERROR, I18nService.tr("确认前检查文件状态失败: {}", e.getMessage()), null, null);
                }
            }
            return applyLocked(rawPath, oldText, newText, dryRun);
        } finally {
            lock.unlock();
            if (!lock.hasQueuedThreads()) {
                PATH_LOCKS.remove(lockPath, lock);
            }
        }
    }

    private PatchResult applyLocked(String rawPath, String oldText, String newText, boolean dryRun) {
        if (oldText == null || oldText.isEmpty()) {
            return new PatchResult(Status.ERROR, I18nService.tr("要替换的原文为空"), null, null);
        }
        if (!withinContentLimit(oldText) || !withinContentLimit(newText)) {
            return new PatchResult(Status.ERROR, I18nService.tr("编辑内容超过单次写入上限"), null, null);
        }
        Path target;
        String content;
        try {
            target = sandbox.resolveWrite(rawPath);
            content = Files.exists(target) ? readWithinLimit(target) : null;
        } catch (IOException e) {
            return new PatchResult(Status.ERROR, I18nService.tr("读取目标文件失败: {}", e.getMessage()), null, null);
        } catch (FileOpsException e) {
            return new PatchResult(Status.ERROR, e.getMessage(), null, null);
        }
        if (content == null) {
            return new PatchResult(Status.NOT_FOUND, I18nService.tr("目标文件不存在: {}", rawPath), null, null);
        }

        String newline = content.contains("\r\n") ? "\r\n" : "\n";
        oldText = normalizeNewlines(oldText, newline);
        newText = normalizeNewlines(newText, newline);
        if (protector.containsSensitiveLine(oldText) || protector.containsSensitiveLine(newText)) {
            return new PatchResult(Status.SENSITIVE_REJECTED, I18nService.tr("编辑触及受保护的敏感配置项，已拒绝（该项请人工修改）"), null, null);
        }

        int first = content.indexOf(oldText);
        if (first < 0) {
            return new PatchResult(Status.NOT_FOUND, I18nService.tr("未找到要替换的原文（文件内容可能与所见版本不一致，请重新读取）"), null, null);
        }
        if (content.indexOf(oldText, first + oldText.length()) >= 0) {
            return new PatchResult(Status.NOT_UNIQUE, I18nService.tr("要替换的原文在文件中出现多次，请补充上下文行使其唯一"), null, null);
        }

        String newContent = content.substring(0, first) + newText + content.substring(first + oldText.length());

        if (isYaml(target) && !isValidYaml(newContent)) {
            return new PatchResult(Status.YAML_INVALID, I18nService.tr("替换后的内容 YAML 语法校验未通过，已拒绝写入"), null, null);
        }

        String preview = buildDiffPreview(content, newContent);
        if (dryRun) {
            return PatchResult.ok(I18nService.tr("校验通过，以下为将写入的变更预览"), preview, newContent);
        }

        try {
            Path backupFile = backup(target);
            atomicWrite(target, newContent);
            recordRevision(target, "edit", backupFile, content, newContent);
        } catch (IOException e) {
            return new PatchResult(Status.ERROR, I18nService.tr("写入失败（原文件未损坏，备份已保留）: {}", e.getMessage()), null, null);
        }
        return PatchResult.ok(I18nService.tr("修改已写入（原文件已备份）"), preview, newContent);
    }

    /**
     * 整文件写（file_write 原语：新建或覆写）。含敏感项的既有文件拒绝整文件写。
     */
    public PatchResult writeWholeFile(String rawPath, String content) {
        return executeWholeFile(rawPath, content, false, "write");
    }

    /**
     * 整文件写 dryRun：执行全部确定性校验不落盘（file_write 确认流的首次调用）；
     * 覆写既有文件时预览为上下文 diff。
     */
    public PatchResult dryRunWholeFile(String rawPath, String content) {
        return executeWholeFile(rawPath, content, true, "write");
    }

    /**
     * 版本恢复（file_revert）：以备份内容整文件回写，变更类型 revert（先备份当前再恢复，
     * 恢复本身也是受审计的写）。
     */
    public PatchResult revert(String rawPath, String restoredContent) {
        return executeWholeFile(rawPath, restoredContent, false, "revert", true);
    }

    private PatchResult executeWholeFile(String rawPath, String content, boolean dryRun, String changeType) {
        return executeWholeFile(rawPath, content, dryRun, changeType, false);
    }

    private PatchResult executeWholeFile(String rawPath, String content, boolean dryRun, String changeType, boolean trustedRestore) {
        Path target;
        String existing = null;
        try {
            target = sandbox.resolveWrite(rawPath);
            if (Files.exists(target)) {
                existing = readWithinLimit(target);
            }
        } catch (IOException e) {
            return new PatchResult(Status.ERROR, I18nService.tr("读取目标文件失败: {}", e.getMessage()), null, null);
        } catch (FileOpsException e) {
            return new PatchResult(Status.ERROR, e.getMessage(), null, null);
        }
        if (content == null || !withinContentLimit(content)) {
            return new PatchResult(Status.ERROR, I18nService.tr("写入内容超过单次写入上限"), null, null);
        }
        if (!trustedRestore && existing != null && protector.containsSensitiveLine(existing)) {
            return new PatchResult(Status.SENSITIVE_REJECTED, I18nService.tr("该文件包含受保护的敏感配置项，禁止整文件写入（请用行级编辑且不触及敏感项）"), null, null);
        }
        if (!trustedRestore && protector.containsSensitiveLine(content)) {
            return new PatchResult(Status.SENSITIVE_REJECTED, I18nService.tr("写入内容包含敏感配置项，已拒绝"), null, null);
        }
        if (isYaml(target) && !isValidYaml(content)) {
            return new PatchResult(Status.YAML_INVALID, I18nService.tr("内容 YAML 语法校验未通过，已拒绝写入"), null, null);
        }
        String preview = buildDiffPreview(existing == null ? "" : existing, content);
        if (dryRun) {
            return PatchResult.ok(I18nService.tr("校验通过，确认后将写入"), preview, content);
        }
        try {
            Path backupFile = existing != null ? backup(target) : null;
            atomicWrite(target, content);
            recordRevision(target, changeType, backupFile, existing == null ? "" : existing, content);
        } catch (IOException e) {
            return new PatchResult(Status.ERROR, I18nService.tr("写入失败: {}", e.getMessage()), null, null);
        }
        return PatchResult.ok(I18nService.tr("文件已写入"), preview, content);
    }

    /**
     * 备份原文件到 backups/&lt;时间戳&gt;/，返回备份文件路径（供版本史引用）。
     */
    private Path backup(Path target) throws IOException {
        Path dir = backupRoot.resolve(LocalDateTime.now().format(BACKUP_DIR_FORMAT));
        String pathToken = Integer.toHexString(target.toAbsolutePath().normalize().toString().hashCode());
        Path uniqueDir = dir.resolve(pathToken).resolve(UUID.randomUUID().toString());
        Files.createDirectories(uniqueDir);
        Path backupFile = uniqueDir.resolve(target.getFileName());
        Files.copy(target, backupFile, StandardCopyOption.COPY_ATTRIBUTES);
        return backupFile;
    }

    /**
     * 原子写：临时文件 + move 落盘。ATOMIC_MOVE 失败（Windows 部分文件系统不支持）时
     * 降级为 REPLACE_EXISTING move——窗口极短且备份已在先。
     */
    private void atomicWrite(Path target, String content) throws IOException {
        Path tmp = target.getParent().resolve(target.getFileName() + ".kila-tmp-" + System.nanoTime());
        boolean moved = false;
        try {
            Files.writeString(tmp, content, StandardCharsets.UTF_8);
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException unsupported) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
            moved = true;
        } finally {
            if (!moved) {
                Files.deleteIfExists(tmp);
            }
        }
    }

    private static boolean withinContentLimit(String content) {
        return content != null && content.getBytes(StandardCharsets.UTF_8).length <= MAX_CONTENT_BYTES;
    }

    private static String normalizeNewlines(String text, String newline) {
        return text.replace("\r\n", "\n").replace("\r", "\n").replace("\n", newline);
    }

    /**
     * 上下文 diff 预览（命令行确认消息与 diff_summary 共用；预览 100 行 / 摘要 30 行封顶）。
     */
    private String buildDiffPreview(String oldContent, String newContent) {
        String safeOld = protector.mask(oldContent == null ? "" : oldContent);
        String safeNew = protector.mask(newContent == null ? "" : newContent);
        FileDiffCalculator.RenderedDiff diff = FileDiffCalculator.renderText(safeOld, safeNew, 2, PREVIEW_MAX_LINES);
        return diff.truncated() ? diff.text() + "\n…（预览截断）" : diff.text();
    }

    /**
     * 写入成功后登记版本史（回调异常吞掉——登记失败不影响写主路径）。
     */
    private void recordRevision(Path target, String changeType, Path backupFile, String oldContent, String newContent) {
        if (revisionRecorder == null || serverRoot == null) {
            return;
        }
        try {
            String filePath = serverRoot.relativize(target).toString().replace('\\', '/');
            String backupRel = backupFile != null ? backupRoot.relativize(backupFile).toString().replace('\\', '/') : null;
            FileDiffCalculator.RenderedDiff diff = FileDiffCalculator.renderText(protector.mask(oldContent == null ? "" : oldContent), protector.mask(newContent == null ? "" : newContent), 2, DIFF_SUMMARY_MAX_LINES);
            revisionRecorder.accept(new WrittenFileRecord(filePath, changeType, backupRel, countLines(oldContent), countLines(newContent), diff.text()));
        } catch (RuntimeException ignored) {
            // 版本史登记失败不影响写主路径
        }
    }

    private static int countLines(String content) {
        if (content == null || content.isEmpty()) {
            return 0;
        }
        return content.split("\n", -1).length;
    }

    private static boolean isYaml(Path path) {
        String name = path.getFileName().toString().toLowerCase();
        return name.endsWith(".yml") || name.endsWith(".yaml");
    }

    private static boolean isValidYaml(String content) {
        try {
            new YamlConfiguration().loadFromString(content);
            return true;
        } catch (org.bukkit.configuration.InvalidConfigurationException | YAMLException e) {
            return false;
        }
    }
}
