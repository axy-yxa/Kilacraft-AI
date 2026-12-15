package com.zm.kilacraftAI.skills.server;

import com.zm.kilacraftAI.llm.LLMProvider;
import com.zm.kilacraftAI.service.fileops.FilePatchExecutor;
import com.zm.kilacraftAI.service.fileops.InMemoryFileRevisionStore;
import com.zm.kilacraftAI.service.fileops.SandboxedFileAccess;
import com.zm.kilacraftAI.service.fileops.SensitiveItemProtector;
import com.zm.kilacraftAI.skills.framework.SkillContext;
import com.zm.kilacraftAI.skills.framework.SkillResult;
import com.zm.kilacraftAI.skills.framework.SkillStatus;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * FileOpsSkill 行为契约：派发守卫、原语 action（含确认流）、apply_intent 内环组合场景
 * （定位→窗口→创作→校验→反馈轮次→暂存命中落盘 / 落空重新预览——「预览=应用」红线）。
 *
 * <p>LLM 经 mock Provider 按序出队响应并捕获 user 内容；文件系统用 @TempDir 真实读写。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-18
 */
class FileOpsSkillTest {

    @TempDir
    Path serverRoot;

    @TempDir
    Path backupRoot;

    private static final UUID PID = UUID.randomUUID();

    private Player player;
    private LLMProvider provider;
    private FileOpsSkill.FileOpsComponents components;
    private InMemoryFileRevisionStore revisions;
    private final Queue<String> llmResponses = new ArrayDeque<>();
    private final List<String> llmUserContents = new ArrayList<>();
    private FileOpsSkill skill;

    @BeforeEach
    void setUp() throws IOException {
        player = mock(Player.class);
        when(player.hasPermission(anyString())).thenReturn(true);
        when(player.getUniqueId()).thenReturn(PID);
        when(player.getName()).thenReturn("Op");
        provider = mock(LLMProvider.class);
        when(provider.processRequestWithCustomSystemPrompt(anyString(), any(), any(), any(), anyString(),
                anyBoolean(), anyBoolean(), anyBoolean(), any()))
                .thenAnswer(inv -> {
                    llmUserContents.add(inv.getArgument(0));
                    String response = llmResponses.poll();
                    // 模拟生产行为：响应经 handler.showResponse 交付（SkillInternalCallSupport 依赖它完成 future）
                    if (response != null) {
                        ((com.zm.kilacraftAI.handler.AIResponseHandler) inv.getArgument(3)).showResponse(response);
                    }
                    return CompletableFuture.completedFuture(response);
                });
        skill = newSkill();
        Files.createDirectories(serverRoot.resolve("plugins/Kilacraft-AI"));
    }

    private FileOpsSkill newSkill() {
        SensitiveItemProtector protector = new SensitiveItemProtector();
        SandboxedFileAccess sandbox = new SandboxedFileAccess(serverRoot, List.of("plugins", "logs"));
        revisions = new InMemoryFileRevisionStore();
        FilePatchExecutor executor = new FilePatchExecutor(sandbox, protector, backupRoot, serverRoot, r ->
                revisions.record(new com.zm.kilacraftAI.db.model.FileRevisionEntry(0, r.filePath(), "",
                        PID.toString(), r.changeType(), r.oldBackupPath(), r.oldLines(), r.newLines(),
                        r.diffSummary(), "file_ops", "test", 1, System.currentTimeMillis())));
        components = new FileOpsSkill.FileOpsComponents(
                sandbox, protector, executor, serverRoot, List.of("plugins", "logs"),
                1000, 256 * 1024L, 3, 5, 5, revisions, backupRoot);
        return new TestableSkill(components, provider);
    }

    private static final class TestableSkill extends FileOpsSkill {
        private final FileOpsComponents components;
        private final LLMProvider providerOverride;

        private TestableSkill(FileOpsComponents components, LLMProvider providerOverride) {
            this.components = components;
            this.providerOverride = providerOverride;
        }

        @Override
        FileOpsComponents componentsConfig() {
            return components;
        }

        @Override
        FileOpsComponents componentsConfig(SkillContext ctx) {
            return components;
        }

        @Override
        LLMProvider resolveProvider() {
            return providerOverride;
        }
    }

    private Path writeFile(String rel, String content) throws IOException {
        Path p = serverRoot.resolve(rel);
        Files.createDirectories(p.getParent());
        Files.writeString(p, content);
        return p;
    }

    private SkillResult run(String action, Map<String, String> entities) throws Exception {
        return skill.execute(new SkillContext(player, action, entities)).get(10, TimeUnit.SECONDS);
    }

    private SkillResult runConfirmed(String action, Map<String, String> entities) throws Exception {
        return skill.execute(new SkillContext(player, action, entities).withConfirmed(true))
                .get(10, TimeUnit.SECONDS);
    }

    private static Map<String, String> entities(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }

    private static String locateJson(String file, String... patterns) {
        String joined = String.join("\",\"", patterns);
        return "{\"file\":\"" + file + "\",\"search_patterns\":[\"" + joined + "\"]}";
    }

    /**
     * 大文件 fixture：>110 行（超出创作窗口），目标键位于指定行附近。
     */
    private Path writeLargeFile(String rel, int targetLine, String targetLine1, String targetLine2)
            throws IOException {
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= 150; i++) {
            if (i == targetLine) {
                sb.append(targetLine1).append('\n');
                sb.append(targetLine2).append('\n');
                i++;
            } else {
                sb.append("# 填充行 ").append(i).append('\n');
            }
        }
        return writeFile(rel, sb.toString());
    }

    private static String patchJson(String oldText, String newText) {
        return "{\"old_text\":" + jsonStr(oldText) + ",\"new_text\":" + jsonStr(newText) + "}";
    }

    private static String jsonStr(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"";
    }

    // ==================== 派发与守卫 ====================

    @Test
    void nullPlayerRejected() throws Exception {
        SkillResult r = skill.execute(new SkillContext(null, "file_read", Map.of("path", "plugins/a.yml")))
                .get(5, TimeUnit.SECONDS);
        assertEquals(SkillStatus.FAILURE, r.getStatus());
        assertTrue(r.getMessage().contains("仅限玩家"));
    }

    @Test
    void basePermissionRejected() throws Exception {
        when(player.hasPermission("kilacraft.server.read")).thenReturn(false);
        SkillResult r = run("file_read", entities("path", "plugins/Kilacraft-AI/config.yml"));
        assertEquals(SkillStatus.FAILURE, r.getStatus());
        assertTrue(r.getMessage().contains("没有权限"));
    }

    @Test
    void unknownActionRejected() throws Exception {
        assertEquals(SkillStatus.FAILURE, run("file_delete", Map.of()).getStatus());
    }

    // ==================== file_read ====================

    @Test
    void fileReadWindowNumberedAndMasked() throws Exception {
        writeFile("plugins/Kilacraft-AI/llm.yml", "api_key: sk-real\nmodel: chat\nmax_tokens: 600\n");
        SkillResult r = run("file_read",
                entities("path", "plugins/Kilacraft-AI/llm.yml", "offset", "1", "limit", "10"));
        assertEquals(SkillStatus.SUCCESS, r.getStatus());
        assertTrue(r.getMessage().contains("api_key: ***"), "敏感值读侧掩码");
        assertFalse(r.getMessage().contains("sk-real"), "密钥不得出现在 message");
        assertTrue(r.getMessage().contains("max_tokens: 600"), "非敏感行原样");
        assertTrue(r.getMessage().contains("    1 | "), "行号锚定格式");
        Map<?, ?> data = (Map<?, ?>) r.getData();
        assertEquals(3, data.get("total_lines"));
        assertEquals(1, data.get("start_line"));
    }

    @Test
    void fileReadOutsideWhitelistRejected() throws Exception {
        SkillResult r = run("file_read", entities("path", "world/level.dat"));
        assertEquals(SkillStatus.FAILURE, r.getStatus());
        assertTrue(r.getMessage().contains("白名单"));
    }

    @Test
    void fileReadMissingParamRejected() throws Exception {
        SkillResult r = run("file_read", Map.of());
        assertEquals(SkillStatus.FAILURE, r.getStatus());
        assertTrue(r.getMessage().contains("缺少参数"));
    }

    // ==================== file_search / file_list ====================

    @Test
    void fileSearchHitsWithMaskedSensitiveText() throws Exception {
        writeFile("plugins/Kilacraft-AI/llm.yml", "api_key: sk-real\nmodel: chat\n");
        SkillResult r = run("file_search",
                entities("target", "plugins/Kilacraft-AI/llm.yml", "pattern", "API_KEY"));
        assertEquals(SkillStatus.SUCCESS, r.getStatus());
        assertTrue(r.getMessage().contains("命中 1 处"), "大小写不敏感命中");
        assertTrue(r.getMessage().contains("***"), "命中行文本掩码");
        List<?> matches = (List<?>) ((Map<?, ?>) r.getData()).get("matches");
        assertEquals(1, matches.size());
    }

    @Test
    void fileSearchDirectoryRecursive() throws Exception {
        writeFile("plugins/A/config.yml", "target_key: 1\n");
        writeFile("plugins/B/deep.yml", "target_key: 2\n");
        SkillResult r = run("file_search", entities("target", "plugins", "pattern", "target_key"));
        assertEquals(SkillStatus.SUCCESS, r.getStatus());
        assertEquals(2, ((Map<?, ?>) r.getData()).get("match_count"));
    }

    @Test
    void fileListPatternFilter() throws Exception {
        Files.createDirectories(serverRoot.resolve("plugins/DirA"));
        writeFile("plugins/one.yml", "a: 1\n");
        writeFile("plugins/two.txt", "b: 2\n");
        SkillResult r = run("file_list", entities("dir", "plugins", "pattern", "*.yml"));
        assertEquals(SkillStatus.SUCCESS, r.getStatus());
        List<?> entries = (List<?>) ((Map<?, ?>) r.getData()).get("entries");
        assertEquals(1, entries.size());
        assertEquals("one.yml", ((Map<?, ?>) entries.get(0)).get("name"));
    }

    // ==================== file_edit 确认流 ====================

    @Test
    void fileEditFirstCallPreviewsWithoutWriting() throws Exception {
        Path file = writeFile("plugins/Kilacraft-AI/config.yml", "retrieval:\n  top_n: 5\n");
        SkillResult r = run("file_edit", entities("path", "plugins/Kilacraft-AI/config.yml",
                "old_text", "  top_n: 5", "new_text", "  top_n: 15"));
        assertEquals(SkillStatus.NEED_INFO, r.getStatus());
        assertTrue(r.getMessage().contains("-   top_n: 5"), "预览含原文行");
        assertTrue(r.getMessage().contains("+   top_n: 15"), "预览含新文行");
        assertEquals("retrieval:\n  top_n: 5\n", Files.readString(file), "首轮不得落盘");
    }

    @Test
    void fileEditConfirmedReplayAppliesExactly() throws Exception {
        Path file = writeFile("plugins/Kilacraft-AI/config.yml", "retrieval:\n  top_n: 5\n");
        run("file_edit", entities("path", "plugins/Kilacraft-AI/config.yml",
                "old_text", "  top_n: 5", "new_text", "  top_n: 15"));
        SkillResult r = runConfirmed("file_edit", entities("path", "plugins/Kilacraft-AI/config.yml",
                "old_text", "  top_n: 5", "new_text", "  top_n: 15"));
        assertEquals(SkillStatus.SUCCESS, r.getStatus());
        assertEquals("retrieval:\n  top_n: 15\n", Files.readString(file));
        assertTrue(Files.walk(backupRoot).anyMatch(p -> p.getFileName().toString().equals("config.yml")),
                "落盘前已备份");
        assertEquals(true, ((Map<?, ?>) r.getData()).get("applied"));
    }

    @Test
    void fileEditWritePermissionEnforcedInHandler() throws Exception {
        when(player.hasPermission("kilacraft.server.write")).thenReturn(false);
        SkillResult r = run("file_edit", entities("path", "plugins/Kilacraft-AI/config.yml",
                "old_text", "a", "new_text", "b"));
        assertEquals(SkillStatus.FAILURE, r.getStatus());
        assertTrue(r.getMessage().contains("没有权限"));
    }

    @Test
    void fileEditSensitiveOldTextRejected() throws Exception {
        writeFile("plugins/Kilacraft-AI/llm.yml", "api_key: sk-real\nmodel: chat\n");
        SkillResult r = run("file_edit", entities("path", "plugins/Kilacraft-AI/llm.yml",
                "old_text", "api_key: sk-real", "new_text", "api_key: sk-new"));
        assertEquals(SkillStatus.FAILURE, r.getStatus());
        assertTrue(r.getMessage().contains("敏感"));
    }

    @Test
    void fileEditNotUniqueRejectedWithGuidance() throws Exception {
        writeFile("plugins/Kilacraft-AI/config.yml", "key: one\nkey: one\n");
        SkillResult r = run("file_edit", entities("path", "plugins/Kilacraft-AI/config.yml",
                "old_text", "key: one", "new_text", "key: two"));
        assertEquals(SkillStatus.FAILURE, r.getStatus());
        assertTrue(r.getMessage().contains("多次"));
    }

    // ==================== file_write ====================

    @Test
    void fileWriteConfirmFlowAndSensitiveExistingFileBlocked() throws Exception {
        SkillResult first = run("file_write",
                entities("path", "plugins/Kilacraft-AI/new.yml", "content", "a: 1\n"));
        assertEquals(SkillStatus.NEED_INFO, first.getStatus(), "首轮只预览");
        assertFalse(Files.exists(serverRoot.resolve("plugins/Kilacraft-AI/new.yml")));

        SkillResult confirmed = runConfirmed("file_write",
                entities("path", "plugins/Kilacraft-AI/new.yml", "content", "a: 1\n"));
        assertEquals(SkillStatus.SUCCESS, confirmed.getStatus());
        assertEquals("a: 1\n", Files.readString(serverRoot.resolve("plugins/Kilacraft-AI/new.yml")));

        writeFile("plugins/Kilacraft-AI/llm.yml", "api_key: sk-real\n");
        SkillResult sensitive = run("file_write",
                entities("path", "plugins/Kilacraft-AI/llm.yml", "content", "api_key: ***\n"));
        assertEquals(SkillStatus.FAILURE, sensitive.getStatus());
        assertTrue(sensitive.getMessage().contains("整文件"), "含敏感项文件禁整文件写");
    }

    // ==================== apply_intent 内环组合 ====================

    @Test
    void applyIntentFullLoopThenConfirmStashHitAppliesPreviewedPatch() throws Exception {
        Path file = writeFile("plugins/Kilacraft-AI/config.yml",
                "retrieval:\n  top_n: 5\n  threshold: 0.2\n");
        // 小文件（≤110 行）自适应直读：跳过定位调用，仅一次创作调用
        llmResponses.add(patchJson("  top_n: 5", "  top_n: 15"));

        SkillResult preview = run("apply_intent",
                entities("target", "plugins/Kilacraft-AI/config.yml", "intent", "把检索返回片段数量调大"));
        assertEquals(SkillStatus.NEED_INFO, preview.getStatus());
        assertTrue(preview.getMessage().contains("+   top_n: 15"), "预览含新文");
        assertEquals("retrieval:\n  top_n: 5\n  threshold: 0.2\n", Files.readString(file), "预览轮不落盘");
        assertEquals(1, llmUserContents.size(), "小文件路径仅创作一次调用（零定位）");
        assertTrue(llmUserContents.get(0).contains("把检索返回片段数量调大"), "创作调用携带意图");
        assertTrue(llmUserContents.get(0).contains("top_n: 5"), "创作调用携带全文窗口原文");

        // 确认重放：暂存命中 → 原样落盘，零 LLM 调用
        SkillResult applied = runConfirmed("apply_intent",
                entities("target", "plugins/Kilacraft-AI/config.yml", "intent", "把检索返回片段数量调大"));
        assertEquals(SkillStatus.SUCCESS, applied.getStatus());
        assertEquals("retrieval:\n  top_n: 15\n  threshold: 0.2\n", Files.readString(file),
                "落盘的正是预览的那份 patch");
        verify(provider, times(1)).processRequestWithCustomSystemPrompt(anyString(), any(), any(), any(),
                anyString(), anyBoolean(), anyBoolean(), anyBoolean(), any());
        assertEquals(true, ((Map<?, ?>) applied.getData()).get("applied"));
    }

    @Test
    void applyIntentStashMissReconfirmsWithoutWriting() throws Exception {
        writeFile("plugins/Kilacraft-AI/config.yml", "retrieval:\n  top_n: 5\n");
        llmResponses.add(locateJson("plugins/Kilacraft-AI/config.yml", "top_n"));
        llmResponses.add(patchJson("  top_n: 5", "  top_n: 15"));

        // 未经过预览直接确认（暂存空——模拟过期/重启）：必须只重新预览，不落盘
        SkillResult r = runConfirmed("apply_intent",
                entities("target", "plugins/Kilacraft-AI/config.yml", "intent", "调大 top_n"));
        assertEquals(SkillStatus.NEED_INFO, r.getStatus(), "落空路径只允许重新预览");
        assertTrue(r.getMessage().contains("已过期"), "重新预览需说明原因");
        assertTrue(Files.readString(serverRoot.resolve("plugins/Kilacraft-AI/config.yml")).contains("top_n: 5"),
                "预览=应用红线：未见过的 patch 绝不落盘");
    }

    @Test
    void applyIntentFeedbackRoundRecoversFromBadPatch() throws Exception {
        writeFile("plugins/Kilacraft-AI/config.yml", "retrieval:\n  top_n: 5\n");
        llmResponses.add(patchJson("  top_n: 99", "  top_n: 15"));
        llmResponses.add(patchJson("  top_n: 5", "  top_n: 15"));

        SkillResult r = run("apply_intent",
                entities("target", "plugins/Kilacraft-AI/config.yml", "intent", "调大 top_n"));
        assertEquals(SkillStatus.NEED_INFO, r.getStatus(), "第一轮失配后第二轮应收敛");
        assertEquals(2, llmUserContents.size(), "小文件路径：创作 2 轮（零定位）");
        assertTrue(llmUserContents.get(1).contains("未找到"), "反馈轮携带上轮错误");
    }

    @Test
    void applyIntentLargeFileLocatesViaMultiCandidateGrep() throws Exception {
        writeLargeFile("plugins/Kilacraft-AI/big.yml", 140, "  backup_retention: 7", "  backup_interval: 60");
        llmResponses.add(locateJson("plugins/Kilacraft-AI/big.yml", "zzz_no_such", "backup"));
        llmResponses.add(patchJson("  backup_retention: 7", "  backup_retention: 30"));

        SkillResult r = run("apply_intent",
                entities("target", "plugins/Kilacraft-AI/big.yml", "intent", "把备份保留数量改成 30"));
        assertEquals(SkillStatus.NEED_INFO, r.getStatus(), "多候选中第二个应 grep 命中（本地尝试不烧 LLM）");
        assertEquals(2, llmUserContents.size(), "定位 1 次（含无效候选）+ 创作 1 次");
        assertTrue(r.getMessage().contains("+   backup_retention: 30"));
    }

    @Test
    void applyIntentLocateReplansOnAllCandidatesMiss() throws Exception {
        writeLargeFile("plugins/Kilacraft-AI/big.yml", 140, "  backup_retention: 7", "  backup_interval: 60");
        llmResponses.add(locateJson("plugins/Kilacraft-AI/big.yml", "zzz_aaa", "zzz_bbb"));
        llmResponses.add(locateJson("plugins/Kilacraft-AI/big.yml", "backup"));
        llmResponses.add(patchJson("  backup_retention: 7", "  backup_retention: 30"));

        SkillResult r = run("apply_intent",
                entities("target", "plugins/Kilacraft-AI/big.yml", "intent", "把备份保留数量改成 30"));
        assertEquals(SkillStatus.NEED_INFO, r.getStatus());
        assertEquals(3, llmUserContents.size(), "全 miss 重规划 1 次 + 命中定位不再重规划 + 创作 1 次");
        assertTrue(llmUserContents.get(1).contains("均无命中"), "重规划携带全 miss 反馈");
    }

    @Test
    void applyIntentRoundsExhaustedFailsWithLastIssue() throws Exception {
        writeLargeFile("plugins/Kilacraft-AI/big.yml", 140, "  backup_retention: 7", "  backup_interval: 60");
        llmResponses.add(locateJson("plugins/Kilacraft-AI/big.yml", "backup"));
        for (int i = 0; i < 3; i++) {
            llmResponses.add(patchJson("  wrong_" + i + ": x", "  y: z"));
        }
        SkillResult r = run("apply_intent",
                entities("target", "plugins/Kilacraft-AI/big.yml", "intent", "把备份保留数量改成 30"));
        assertEquals(SkillStatus.FAILURE, r.getStatus());
        assertTrue(r.getMessage().contains("轮内未产出"));
    }

    @Test
    void applyIntentMalformedLlmOutputFails() throws Exception {
        writeFile("plugins/Kilacraft-AI/config.yml", "retrieval:\n  top_n: 5\n");
        llmResponses.add("这不是 JSON");
        SkillResult r = run("apply_intent",
                entities("target", "plugins/Kilacraft-AI/config.yml", "intent", "调大 top_n"));
        assertEquals(SkillStatus.FAILURE, r.getStatus());
        assertTrue(r.getMessage().contains("格式异常"));
    }

    @Test
    void applyIntentWritePermissionEnforced() throws Exception {
        when(player.hasPermission("kilacraft.server.write")).thenReturn(false);
        SkillResult r = run("apply_intent",
                entities("target", "plugins/Kilacraft-AI/config.yml", "intent", "x"));
        assertEquals(SkillStatus.FAILURE, r.getStatus());
        assertTrue(r.getMessage().contains("没有权限"));
    }

    @Test
    void applyIntentProviderNullFails() throws Exception {
        skill = new TestableSkill(components, null);
        writeFile("plugins/Kilacraft-AI/config.yml", "a: 1\n");
        SkillResult r = runConfirmed("apply_intent",
                entities("target", "plugins/Kilacraft-AI/config.yml", "intent", "x"));
        assertEquals(SkillStatus.FAILURE, r.getStatus());
        assertTrue(r.getMessage().contains("未初始化"));
    }

    // ==================== file_revert 版本恢复 ====================

    @Test
    void fileRevertListsHistoryWithoutRevisionId() throws Exception {
        Path file = writeFile("plugins/Kilacraft-AI/config.yml", "retrieval:\n  top_n: 5\n");
        runConfirmed("file_edit", entities("path", "plugins/Kilacraft-AI/config.yml",
                "old_text", "  top_n: 5", "new_text", "  top_n: 15"));

        SkillResult r = run("file_revert", entities("path", "plugins/Kilacraft-AI/config.yml"));
        assertEquals(SkillStatus.NEED_INFO, r.getStatus(), "未指定版本号时列出历史走确认流");
        assertTrue(r.getMessage().contains("历史版本"), "列出历史版本");
        assertTrue(r.getMessage().contains("edit"), "列表含变更类型");
        assertEquals(1, revisions.all().size(), "确认的 file_edit 已登记版本史");
    }

    @Test
    void fileRevertPreviewThenConfirmRestoresBackup() throws Exception {
        writeFile("plugins/Kilacraft-AI/config.yml", "retrieval:\n  top_n: 5\n");
        runConfirmed("file_edit", entities("path", "plugins/Kilacraft-AI/config.yml",
                "old_text", "  top_n: 5", "new_text", "  top_n: 15"));
        long revisionId = revisions.all().get(0).getId();

        SkillResult preview = run("file_revert",
                entities("path", "plugins/Kilacraft-AI/config.yml", "revision", String.valueOf(revisionId)));
        assertEquals(SkillStatus.NEED_INFO, preview.getStatus(), "恢复前先出 diff 预览");
        assertTrue(preview.getMessage().contains("-   top_n: 15"), "预览含当前内容（-）");
        assertTrue(preview.getMessage().contains("+   top_n: 5"), "预览含恢复内容（+）");

        SkillResult restored = runConfirmed("file_revert",
                entities("path", "plugins/Kilacraft-AI/config.yml", "revision", String.valueOf(revisionId)));
        assertEquals(SkillStatus.SUCCESS, restored.getStatus());
        assertEquals("retrieval:\n  top_n: 5\n", Files.readString(serverRoot.resolve("plugins/Kilacraft-AI/config.yml")),
                "文件回滚到历史版本");
        assertEquals(2, revisions.all().size(), "恢复本身也写一条 revert 版本史");
        assertEquals("revert", revisions.all().get(1).getChangeType());
    }

    @Test
    void fileRevertUnknownRevisionFails() throws Exception {
        writeFile("plugins/Kilacraft-AI/config.yml", "a: 1\n");
        runConfirmed("file_edit", entities("path", "plugins/Kilacraft-AI/config.yml",
                "old_text", "a: 1", "new_text", "a: 2"));
        SkillResult r = run("file_revert",
                entities("path", "plugins/Kilacraft-AI/config.yml", "revision", "999"));
        assertEquals(SkillStatus.FAILURE, r.getStatus());
        assertTrue(r.getMessage().contains("不存在"));
    }

    @Test
    void fileRevertNoHistoryFails() throws Exception {
        writeFile("plugins/Kilacraft-AI/config.yml", "a: 1\n");
        SkillResult r = run("file_revert", entities("path", "plugins/Kilacraft-AI/config.yml"));
        assertEquals(SkillStatus.FAILURE, r.getStatus());
        assertTrue(r.getMessage().contains("历史版本记录"));
    }

    @Test
    void fileRevertWritePermissionEnforced() throws Exception {
        when(player.hasPermission("kilacraft.server.write")).thenReturn(false);
        SkillResult r = run("file_revert", entities("path", "plugins/Kilacraft-AI/config.yml"));
        assertEquals(SkillStatus.FAILURE, r.getStatus());
        assertTrue(r.getMessage().contains("没有权限"));
    }

    // ==================== parseInnerLoopJson 容错 ====================

    @Test
    void parseInnerLoopJsonToleratesFences() {
        var obj = FileOpsSkill.parseInnerLoopJson("```json\n{\"file\":\"a.yml\"}\n```");
        assertEquals("a.yml", obj.get("file").getAsString());
        assertNotNull(FileOpsSkill.parseInnerLoopJson("前言 {\"k\":\"v\"} 后记"));
        assertThrows(Exception.class, () -> FileOpsSkill.parseInnerLoopJson("完全没有 JSON"));
    }

    // ==================== sanitizeLifecyclePayload 路由 ====================

    @Test
    void sanitizeLifecyclePayloadRoutesBySkillName() {
        // 非 file_ops 载荷原样透传（各技能已在产出侧自行掩码）
        assertEquals("password: abc", FileOpsSkill.sanitizeLifecyclePayload("log_analyze", "password: abc"));
        assertNull(FileOpsSkill.sanitizeLifecyclePayload("file_ops", null));
        // file_ops 载荷走敏感项掩码（单测无插件实例，退默认敏感键集）
        String masked = FileOpsSkill.sanitizeLifecyclePayload("file_ops", "password: abc123\napi_key: sk-123456");
        assertTrue(masked.contains("password: ***"), "密码赋值须掩码");
        assertTrue(masked.contains("api_key: ***"), "密钥赋值须掩码");
        assertFalse(masked.contains("abc123"), "敏感值不得残留在生命周期载荷");
        assertFalse(masked.contains("sk-123456"), "密钥不得残留在生命周期载荷");
    }
}
