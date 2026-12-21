package com.zm.kilacraftAI.skills.server;

import com.zm.kilacraftAI.service.fileops.FileOpsException;
import com.zm.kilacraftAI.service.fileops.SandboxedFileAccess;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 文件原语沙箱的受保护根：配置归档 {@code config-backups/} 与 AI 文件编辑备份 {@code backups/} 都不可读写，
 * 数据目录里的普通配置不受影响。
 *
 * @author Zm_Mmm
 * @since 2026-12-21
 */
class FileOpsProtectedRootsTest {

    @TempDir
    Path serverRoot;

    @Test
    @DisplayName("config-backups/ 与 backups/ 下的文件读写都被拒绝，数据目录里的普通配置仍可读")
    void configArchivesAreProtected() throws IOException {
        Path dataFolder = serverRoot.resolve("plugins/Kilacraft-AI");
        Files.createDirectories(dataFolder.resolve("config-backups/v2-to-v3-20260101-000000"));
        Files.createDirectories(dataFolder.resolve("backups/20260101-000000"));
        Files.writeString(dataFolder.resolve("config-backups/v2-to-v3-20260101-000000/llm.yml"), "llm:\n  api_key: secret\n", StandardCharsets.UTF_8);
        Files.writeString(dataFolder.resolve("backups/20260101-000000/llm.yml"), "old\n", StandardCharsets.UTF_8);
        Files.writeString(dataFolder.resolve("llm.yml"), "llm:\n  api_key: current\n", StandardCharsets.UTF_8);
        SandboxedFileAccess sandbox = new SandboxedFileAccess(serverRoot, List.of("plugins", "logs"), FileOpsSkill.protectedRoots(dataFolder));

        FileOpsException rejected = assertThrows(FileOpsException.class, () -> sandbox.resolveRead("plugins/Kilacraft-AI/config-backups/v2-to-v3-20260101-000000/llm.yml"));
        assertTrue(rejected.getMessage().contains("受保护目录"), rejected.getMessage());
        assertThrows(FileOpsException.class, () -> sandbox.resolveWrite("plugins/Kilacraft-AI/config-backups/new.txt"));
        assertThrows(FileOpsException.class, () -> sandbox.resolveRead("plugins/Kilacraft-AI/backups/20260101-000000/llm.yml"));
        assertDoesNotThrow(() -> sandbox.resolveRead("plugins/Kilacraft-AI/llm.yml"));
    }
}
