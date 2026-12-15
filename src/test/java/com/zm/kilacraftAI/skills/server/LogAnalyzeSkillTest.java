package com.zm.kilacraftAI.skills.server;

import com.zm.kilacraftAI.service.fileops.SandboxedFileAccess;
import com.zm.kilacraftAI.service.fileops.SensitiveItemProtector;
import com.zm.kilacraftAI.skills.framework.SkillContext;
import com.zm.kilacraftAI.skills.framework.SkillResult;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * LogAnalyzeSkill 执行层行为契约：时间窗检索（级别/关键词/轮转 gz/敏感掩码）、
 * 尾部读取（行号/截断/gz）、参数守卫（裸文件名、双空检索、非法级别/时间窗）。
 *
 * <p>文件系统用 @TempDir 真实读写；经 componentsConfig 注入沙箱（白名单 plugins/logs/crash-reports）。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-25
 */
class LogAnalyzeSkillTest {

    @TempDir
    Path serverRoot;

    private LogAnalyzeSkill skill;

    @BeforeEach
    void setUp() throws IOException {
        skill = new TestableSkill(serverRoot);
        Files.createDirectories(serverRoot.resolve("logs"));
    }

    private static final class TestableSkill extends LogAnalyzeSkill {
        private final Components components;

        private TestableSkill(Path serverRoot) {
            this.components = new Components(
                    new SandboxedFileAccess(serverRoot, List.of("plugins", "logs", "crash-reports")),
                    new SensitiveItemProtector());
        }

        @Override
        Components componentsConfig() {
            return components;
        }
    }

    private void writeLog(String rel, String content) throws IOException {
        Path p = serverRoot.resolve(rel);
        Files.createDirectories(p.getParent());
        Files.writeString(p, content, StandardCharsets.UTF_8);
    }

    private Path writeGz(String rel, String content) throws IOException {
        Path p = serverRoot.resolve(rel);
        Files.createDirectories(p.getParent());
        try (GZIPOutputStream gz = new GZIPOutputStream(Files.newOutputStream(p))) {
            gz.write(content.getBytes(StandardCharsets.UTF_8));
        }
        return p;
    }

    private SkillResult run(String action, Map<String, String> entities) throws Exception {
        Player player = mock(Player.class);
        when(player.hasPermission(anyString())).thenReturn(true);
        return skill.execute(new SkillContext(player, action, entities)).get(10, TimeUnit.SECONDS);
    }

    private static Map<String, String> entities(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }

    @Test
    void searchKeywordWithEvidenceAndMidlineMasking() throws Exception {
        writeLog("logs/latest.log", """
                [10:00:00] [Server thread/INFO]: Server started
                [10:00:05] [Server thread/ERROR]: Database connection failed (password=hunter2) retrying
                """);
        SkillResult r = run("search", entities("pattern", "database"));
        assertTrue(r.isSuccess());
        assertEquals(1, ((List<?>) r.getDataMap().get("matches")).size());
        assertTrue(r.getEvidence().contains("logs/latest.log:2"), "证据行应带 file:line 锚点");
        assertTrue(r.getEvidence().contains("password=***"), "行中部敏感对应被掩码");
        assertFalse(r.getEvidence().contains("hunter2"));
        assertFalse(r.getMessage().contains("hunter2"), "message 不携带证据原文");
        assertFalse(r.getMessage().contains("── 证据 ──"), "证据分隔标记已随通道迁移移除");
    }

    @Test
    void searchLevelOnlyMatchesPaperAndSpigotFormats() throws Exception {
        writeLog("logs/latest.log", """
                [10:00:00] [Server thread/INFO]: Server started
                [10:00:05] [Server thread/ERROR]: Database connection failed
                [10:00:07 WARN]: Can't keep up! Did the system time change?
                """);
        SkillResult r = run("search", entities("level", "ERROR"));
        assertTrue(r.isSuccess());
        List<?> matches = (List<?>) r.getDataMap().get("matches");
        assertEquals(1, matches.size());
        assertTrue(r.getEvidence().contains("Database connection failed"));
    }

    @Test
    void searchWindowScansRecentRotatedGzButNotOld() throws Exception {
        String recent = LocalDate.now().minusDays(1).format(DateTimeFormatter.ISO_LOCAL_DATE);
        writeGz("logs/" + recent + "-1.log.gz",
                "[09:00:00] [Server thread/ERROR]: Cache miss storm\n");
        writeGz("logs/2020-01-01-1.log.gz",
                "[09:00:00] [Server thread/ERROR]: ancient error\n");
        writeLog("logs/latest.log", "[10:00:00] [Server thread/INFO]: nothing here\n");
        SkillResult r = run("search", entities("pattern", "error", "window", "48h"));
        assertTrue(r.isSuccess());
        assertEquals(2, r.getDataMap().get("files_searched"), "48h 窗只含 latest + 昨日轮转");
        assertTrue(r.getEvidence().contains("Cache miss storm"));
        assertFalse(r.getEvidence().contains("ancient error"));
    }

    @Test
    void searchEmptyResultIsSuccessWithZeroCount() throws Exception {
        writeLog("logs/latest.log", "[10:00:00] [Server thread/INFO]: calm\n");
        SkillResult r = run("search", entities("pattern", "nonexistent"));
        assertTrue(r.isSuccess());
        assertEquals(0, r.getDataMap().get("match_count"));
    }

    @Test
    void searchRejectsBothMissingAndInvalidLevelAndWindow() throws Exception {
        assertFalse(run("search", entities()).isSuccess());
        assertFalse(run("search", entities("level", "VERBOSE")).isSuccess());
        assertFalse(run("search", entities("pattern", "x", "window", "3w")).isSuccess());
    }

    @Test
    void tailReturnsNumberedWindowWithTruncation() throws Exception {
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= 30; i++) {
            sb.append("[11:00:%02d] [Server thread/INFO]: line %d%n".formatted(i, i));
        }
        writeLog("logs/latest.log", sb.toString());
        SkillResult r = run("tail", entities("lines", "10"));
        assertTrue(r.isSuccess());
        assertEquals(30, r.getDataMap().get("total_lines"));
        assertEquals(21, r.getDataMap().get("start_line"));
        assertEquals(30, r.getDataMap().get("end_line"));
        assertEquals(Boolean.TRUE, r.getDataMap().get("truncated"));
        assertTrue(r.getMessage().contains("line 30"));
    }

    @Test
    void tailReadsRotatedGz() throws Exception {
        writeGz("logs/2026-08-24-1.log.gz", "[09:00:00] [Server thread/INFO]: gz line\n");
        SkillResult r = run("tail", entities("file", "2026-08-24-1.log.gz"));
        assertTrue(r.isSuccess());
        assertEquals(1, r.getDataMap().get("total_lines"));
        assertTrue(r.getMessage().contains("gz line"));
    }

    @Test
    void tailRejectsUnsafeFileNameAndMissingFile() throws Exception {
        assertFalse(run("tail", entities("file", "../config.yml")).isSuccess());
        assertFalse(run("tail", entities("file", "nope.log")).isSuccess());
    }

    @Test
    void searchFailsWhenLogsDirMissing() throws Exception {
        try (var stream = Files.list(serverRoot.resolve("logs"))) {
            for (Path p : stream.toList()) {
                Files.delete(p);
            }
        }
        Files.delete(serverRoot.resolve("logs"));
        assertFalse(run("search", entities("pattern", "x")).isSuccess());
    }
}
