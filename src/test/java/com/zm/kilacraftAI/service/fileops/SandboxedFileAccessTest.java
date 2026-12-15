package com.zm.kilacraftAI.service.fileops;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * 沙箱路径校验契约：白名单内放行、越界/逃逸/非法输入拒绝、段级前缀（/allow 不匹配 /allow2）、
 * 写新文件校验父目录 realpath、符号链接逃逸防护（Windows 权限不足时跳过该用例）。
 *
 * @author Zm_Mmm
 * @since 2026-08-18
 */
class SandboxedFileAccessTest {

    @TempDir
    Path serverRoot;

    @TempDir
    Path outsideRoot;

    private SandboxedFileAccess sandbox;

    @BeforeEach
    void setUp() throws IOException {
        Files.createDirectories(serverRoot.resolve("plugins/MyPlugin"));
        Files.createDirectories(serverRoot.resolve("logs"));
        Files.writeString(serverRoot.resolve("plugins/MyPlugin/config.yml"), "a: 1\n");
        sandbox = new SandboxedFileAccess(serverRoot, List.of("plugins", "logs"));
    }

    @Test
    void readWithinRootResolves() throws IOException {
        Path resolved = sandbox.resolveRead("plugins/MyPlugin/config.yml");
        assertTrue(resolved.toString().contains("MyPlugin"));
        assertEquals("a: 1\n", assertRead(resolved));
    }

    @Test
    void absolutePathWithinRootAllowed() throws IOException {
        Path resolved = sandbox.resolveRead(serverRoot.resolve("logs").toString());
        assertEquals(serverRoot.resolve("logs").toRealPath(), resolved);
    }

    @Test
    void outsideRootRejected() throws IOException {
        Files.writeString(outsideRoot.resolve("evil.txt"), "x");
        assertThrows(FileOpsException.class, () -> sandbox.resolveRead(outsideRoot.resolve("evil.txt").toString()));
    }

    @Test
    void dotDotEscapeRejected() {
        assertThrows(FileOpsException.class, () -> sandbox.resolveRead("plugins/../server.properties"));
    }

    @Test
    void illegalInputRejected() {
        assertThrows(FileOpsException.class, () -> sandbox.resolveRead(null));
        assertThrows(FileOpsException.class, () -> sandbox.resolveRead("  "));
        assertThrows(FileOpsException.class, () -> sandbox.resolveRead("plugins/My\u0000Plugin/config.yml"));
    }

    @Test
    void segmentPrefixDoesNotMatchSibling() throws IOException {
        // 白名单 logs 不应放过 logs-backup（段级比较，非字符串前缀）
        Files.createDirectories(serverRoot.resolve("logs-backup"));
        Files.writeString(serverRoot.resolve("logs-backup/x.txt"), "x");
        assertThrows(FileOpsException.class, () -> sandbox.resolveRead("logs-backup/x.txt"));
    }

    @Test
    void writeNewFileInExistingDirAllowed() {
        Path target = sandbox.resolveWrite("plugins/MyPlugin/new.yml");
        assertTrue(target.startsWith(serverRoot));
    }

    @Test
    void writeNewFileWithMissingParentRejected() {
        assertThrows(FileOpsException.class, () -> sandbox.resolveWrite("plugins/NotExists/new.yml"));
        assertThrows(FileOpsException.class, () -> sandbox.resolveWrite("outside-dir/new.yml"));
    }

    @Test
    void symlinkEscapeRejected() throws IOException {
        // @TempDir 按方法隔离：本方法内目标文件必须现写，链接指向的文件存在才会触发 realpath 二次校验
        Files.writeString(outsideRoot.resolve("evil.txt"), "x");
        Path link = serverRoot.resolve("plugins/link-to-outside");
        try {
            Files.createSymbolicLink(link, outsideRoot);
        } catch (IOException | UnsupportedOperationException e) {
            assumeTrue(false, "当前环境无法创建符号链接（Windows 权限），跳过");
            return;
        }
        assertThrows(FileOpsException.class, () -> sandbox.resolveRead("plugins/link-to-outside/evil.txt"));
    }

    private String assertRead(Path path) throws IOException {
        return Files.readString(path);
    }
}
