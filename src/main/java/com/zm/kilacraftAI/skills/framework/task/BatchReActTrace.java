package com.zm.kilacraftAI.skills.framework.task;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.i18n.I18nService;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;

/**
 * ReAct-Batch 可观测性 trace——每轮判定产出结构化 JSON，落盘到独立诊断文件（logs/batch_react/），
 * 不注入对话上下文。
 *
 * @author Zm_Mmm
 * @since 2026-08-11
 */
public class BatchReActTrace {

    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private final KilacraftAI plugin;
    private final JsonObject root = new JsonObject();
    private final JsonArray rounds = new JsonArray();
    private final UUID sessionId = UUID.randomUUID();

    public BatchReActTrace(KilacraftAI plugin, String userMessage) {
        this.plugin = plugin;
        root.addProperty("sessionId", sessionId.toString());
        root.addProperty("userMessage", userMessage);
        root.add("rounds", rounds);
    }

    /**
     * 记录一轮执行结果 + 裁决。
     */
    public void recordRound(int round, TaskPlan plan, AnalysisSummary summary, ExecutionVerdict verdict) {
        JsonObject r = new JsonObject();
        r.addProperty("round", round);

        JsonObject planJson = new JsonObject();
        planJson.addProperty("goal", plan.getGoal());
        JsonArray steps = new JsonArray();
        for (TaskStep s : plan.getSteps()) {
            JsonObject step = new JsonObject();
            step.addProperty("id", s.getId());
            step.addProperty("skill", s.getSkillName());
            step.addProperty("action", s.getAction());
            steps.add(step);
        }
        planJson.add("steps", steps);
        r.add("taskPlan", planJson);

        JsonArray results = new JsonArray();
        for (AnalysisSummary.StepResult sr : summary.getResults()) {
            JsonObject res = new JsonObject();
            res.addProperty("stepId", sr.stepId() != null ? sr.stepId() : "");
            res.addProperty("status", sr.status());
            res.addProperty("message", sr.message());
            results.add(res);
        }
        r.add("executionResults", results);

        if (verdict != null) {
            JsonObject verdictJson = new JsonObject();
            verdictJson.addProperty("mode", verdict.mode().name());
            verdictJson.addProperty("reasoning", verdict.reasoning() != null ? verdict.reasoning() : "");
            JsonArray committed = new JsonArray();
            if (verdict.committed() != null) {
                verdict.committed().forEach(committed::add);
            }
            verdictJson.add("committed", committed);
            r.add("verdict", verdictJson);
        }

        rounds.add(r);
    }

    /**
     * 落盘到 plugins/Kilacraft-AI/logs/batch_react/{sessionId}_{timestamp}.json
     * 写入后清理过期 trace 文件（保留最近 {@link #MAX_TRACE_FILES} 个），防磁盘无限增长。
     */
    public void write() {
        try {
            Path dir = plugin.getDataFolder().toPath().resolve("logs/batch_react");
            Files.createDirectories(dir);
            File file = dir.resolve(sessionId.toString().substring(0, 8) + "_" + LocalDateTime.now().format(TIMESTAMP) + ".json").toFile();
            Files.write(file.toPath(), root.toString().getBytes(StandardCharsets.UTF_8));
            cleanupOldTraces(dir);
        } catch (Exception e) {
            PluginLoggerUtil.debug("ReAct闭环", I18nService.tr("BatchReAct trace 写入失败: {}"), e.getMessage());
        }
    }

    private static final int MAX_TRACE_FILES = 50;

    private static void cleanupOldTraces(Path dir) {
        try (var stream = Files.list(dir)) {
            // 按最后修改时间排序（文件名含随机前缀，字典序与时间无关，不能按文件名排）
            List<Path> files = stream.filter(p -> p.toString().endsWith(".json")).sorted(java.util.Comparator.comparingLong(p -> {
                try {
                    return Files.getLastModifiedTime(p).toMillis();
                } catch (java.io.IOException e) {
                    return Long.MAX_VALUE;
                }
            })).toList();
            if (files.size() > MAX_TRACE_FILES) {
                for (int i = 0; i < files.size() - MAX_TRACE_FILES; i++) {
                    Files.deleteIfExists(files.get(i));
                }
            }
        } catch (Exception ignored) {
            // 清理失败不影响 trace 写入
        }
    }
}
