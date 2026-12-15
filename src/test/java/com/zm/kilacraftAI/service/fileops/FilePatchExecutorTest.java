package com.zm.kilacraftAI.service.fileops;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 行级 patch 执行器契约：happy path（校验+备份+原子写）、四类确定性拒绝（未找到/不唯一/
 * 敏感项/YAML 语法）、dryRun 不落盘、含敏感项文件禁整文件写。
 *
 * @author Zm_Mmm
 * @since 2026-08-18
 */
class FilePatchExecutorTest {

    @TempDir
    Path serverRoot;

    @TempDir
    Path backupRoot;

    private FilePatchExecutor executor;

    @BeforeEach
    void setUp() throws IOException {
        Files.createDirectories(serverRoot.resolve("plugins/Kilacraft-AI"));
        SandboxedFileAccess sandbox = new SandboxedFileAccess(serverRoot, List.of("plugins"));
        executor = new FilePatchExecutor(sandbox, new SensitiveItemProtector(), backupRoot);
    }

    private Path writeFile(String relPath, String content) throws IOException {
        Path p = serverRoot.resolve(relPath);
        Files.createDirectories(p.getParent());
        Files.writeString(p, content);
        return p;
    }

    @Test
    void happyPathAppliesPatchWithBackupAndAtomicWrite() throws IOException {
        Path file = writeFile("plugins/Kilacraft-AI/config.yml", "retrieval:\n  top_n: 5\n  threshold: 0.2\n");

        FilePatchExecutor.PatchResult result = executor.apply(
                "plugins/Kilacraft-AI/config.yml", "  top_n: 5", "  top_n: 15");

        assertTrue(result.isSuccess());
        assertTrue(result.preview().contains("-   top_n: 5") && result.preview().contains("+   top_n: 15"));
        assertEquals("retrieval:\n  top_n: 15\n  threshold: 0.2\n", Files.readString(file));
        assertTrue(Files.walk(backupRoot, 1).filter(Files::isDirectory).count() >= 2,
                "备份目录已生成（walk 含自身）");
        String backup = Files.walk(backupRoot).filter(p -> p.getFileName().toString().equals("config.yml"))
                .findFirst().orElseThrow().toString();
        assertTrue(Files.readString(Path.of(backup)).contains("top_n: 5"), "备份保留原内容");
        assertTrue(Files.list(file.getParent()).noneMatch(p -> p.getFileName().toString().contains(".kila-tmp-")),
                "无临时文件残留");
    }

    @Test
    void notFoundRejected() throws IOException {
        writeFile("plugins/Kilacraft-AI/config.yml", "a: 1\n");
        FilePatchExecutor.PatchResult result = executor.apply(
                "plugins/Kilacraft-AI/config.yml", "b: 2", "b: 3");
        assertEquals(FilePatchExecutor.Status.NOT_FOUND, result.status());
    }

    @Test
    void notUniqueRejected() throws IOException {
        writeFile("plugins/Kilacraft-AI/config.yml", "key: one\nkey: one\n");
        FilePatchExecutor.PatchResult result = executor.apply(
                "plugins/Kilacraft-AI/config.yml", "key: one", "key: two");
        assertEquals(FilePatchExecutor.Status.NOT_UNIQUE, result.status());
    }

    @Test
    void sensitiveOldOrNewRejected() throws IOException {
        writeFile("plugins/Kilacraft-AI/llm.yml", "api_key: sk-real\nmodel: chat\n");
        assertEquals(FilePatchExecutor.Status.SENSITIVE_REJECTED,
                executor.apply("plugins/Kilacraft-AI/llm.yml", "api_key: sk-real", "api_key: sk-new").status(),
                "old 触及敏感项");
        assertEquals(FilePatchExecutor.Status.SENSITIVE_REJECTED,
                executor.apply("plugins/Kilacraft-AI/llm.yml", "model: chat", "model: chat\npassword: x").status(),
                "new 引入敏感项同样拒绝");
    }

    @Test
    void nonSensitiveEditInSensitiveFileAllowed() throws IOException {
        Path file = writeFile("plugins/Kilacraft-AI/llm.yml", "api_key: sk-real\nmax_tokens: 600\n");
        FilePatchExecutor.PatchResult result = executor.apply(
                "plugins/Kilacraft-AI/llm.yml", "max_tokens: 600", "max_tokens: 4096");
        assertTrue(result.isSuccess(), "敏感文件的非敏感行编辑放行（max_tokens 非 token 误伤）");
        assertTrue(Files.readString(file).contains("sk-real"), "敏感值原样保留（该行未被触碰）");
    }

    @Test
    void yamlInvalidRejected() throws IOException {
        writeFile("plugins/Kilacraft-AI/config.yml", "a: 1\n");
        FilePatchExecutor.PatchResult result = executor.apply(
                "plugins/Kilacraft-AI/config.yml", "a: 1", "a: [unclosed");
        assertEquals(FilePatchExecutor.Status.YAML_INVALID, result.status());
    }

    @Test
    void dryRunValidatesButDoesNotWrite() throws IOException {
        Path file = writeFile("plugins/Kilacraft-AI/config.yml", "a: 1\n");
        FilePatchExecutor.PatchResult result = executor.dryRun("plugins/Kilacraft-AI/config.yml", "a: 1", "a: 2");
        assertTrue(result.isSuccess());
        assertNotNull(result.preview());
        assertEquals("a: 1\n", Files.readString(file), "dryRun 不落盘");
    }

    @Test
    void wholeFileWriteOnSensitiveFileRejected() throws IOException {
        writeFile("plugins/Kilacraft-AI/llm.yml", "api_key: sk-real\n");
        assertEquals(FilePatchExecutor.Status.SENSITIVE_REJECTED,
                executor.writeWholeFile("plugins/Kilacraft-AI/llm.yml", "api_key: ***\n").status(),
                "含敏感项文件禁整文件写（掩码值写回防线）");
    }

    @Test
    void wholeFileWriteSensitiveContentRejectedAndNormalAllowed() throws IOException {
        assertEquals(FilePatchExecutor.Status.SENSITIVE_REJECTED,
                executor.writeWholeFile("plugins/Kilacraft-AI/new.yml", "password: abc\n").status());
        FilePatchExecutor.PatchResult ok = executor.writeWholeFile("plugins/Kilacraft-AI/new.yml", "b: 2\n");
        assertTrue(ok.isSuccess());
        assertEquals("b: 2\n", Files.readString(serverRoot.resolve("plugins/Kilacraft-AI/new.yml")));
    }

    @Test
    void outsideWhitelistRejected() {
        assertEquals(FilePatchExecutor.Status.ERROR,
                executor.apply("world/level.dat", "a", "b").status(), "白名单外路径（world 目录拒绝）");
    }

    @Test
    void writesRecordRevisionWithBackupReferenceAndDiffSummary() throws IOException {
        List<FilePatchExecutor.WrittenFileRecord> records = new java.util.ArrayList<>();
        SandboxedFileAccess sandbox = new SandboxedFileAccess(serverRoot, List.of("plugins"));
        FilePatchExecutor recordingExecutor = new FilePatchExecutor(sandbox, new SensitiveItemProtector(),
                backupRoot, serverRoot, records::add);

        writeFile("plugins/Kilacraft-AI/config.yml", "a: 1\nb: 2\n");
        FilePatchExecutor.PatchResult edit = recordingExecutor.apply(
                "plugins/Kilacraft-AI/config.yml", "a: 1", "a: 9");
        assertTrue(edit.isSuccess());
        assertEquals(1, records.size());
        FilePatchExecutor.WrittenFileRecord r = records.get(0);
        assertEquals("plugins/Kilacraft-AI/config.yml", r.filePath(), "文件路径为服务器根相对路径");
        assertEquals("edit", r.changeType());
        assertNotNull(r.oldBackupPath(), "编辑写引用备份文件");
        assertTrue(r.diffSummary().contains("- a: 1") && r.diffSummary().contains("+ a: 9"),
                "diff 摘要含变更行");

        FilePatchExecutor.PatchResult created = recordingExecutor.writeWholeFile(
                "plugins/Kilacraft-AI/new.yml", "x: 1\n");
        assertTrue(created.isSuccess());
        assertEquals(2, records.size());
        assertNull(records.get(1).oldBackupPath(), "新建文件无备份引用");
        assertEquals("write", records.get(1).changeType());

        FilePatchExecutor.PatchResult reverted = recordingExecutor.revert(
                "plugins/Kilacraft-AI/config.yml", "a: 1\nb: 2\n");
        assertTrue(reverted.isSuccess());
        assertEquals("revert", records.get(2).changeType(), "恢复本身也是受审计的写");
    }
}
