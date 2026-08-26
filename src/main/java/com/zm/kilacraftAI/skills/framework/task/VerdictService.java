package com.zm.kilacraftAI.skills.framework.task;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.enums.CacheCallTypeEnum;
import com.zm.kilacraftAI.common.util.LLMResponseUtil;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.handler.AIResponseHandler;
import com.zm.kilacraftAI.i18n.I18nService;
import com.zm.kilacraftAI.llm.LLMProvider;
import com.zm.kilacraftAI.skills.framework.EvidenceBudget;
import com.zm.kilacraftAI.skills.framework.SkillResultFormatter;
import com.zm.kilacraftAI.skills.framework.lifecycle.LifecycleHookRegistry;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.RequestLifecycleEvents.VerdictEvent;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;

/**
 * 裁决服务——判断一轮任务执行结果的需求满足度。
 *
 * <p>发起一次独立的轻量 LLM 调用（纯 JSON 输出），产出 {@link ExecutionVerdict}。
 * 与面向玩家的转述调用（{@link LLMAnalysisService}）职责分离：裁决只判断结果好不好，
 * 不生成玩家回复。player 传真实值（保留思考门控能力），画像/元数据经
 * {@code GenericLLMProvider.buildDynamicContext} 的 VERDICT 短路跳过（物理隔离，与意图识别同机制）。</p>
 *
 * <p>异常/超时/解析失败一律降级为 {@code DONE}（默认放行），最坏退化为 PAE 行为。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-11
 */
public class VerdictService {

    /**
     * 裁决调用超时上限（秒）。思考模式（deep_thinking + per-player 开关）下裁决是推理调用，
     * 常见 15-40s+——20s 会误杀正常思考；玩家链路总超时 180s / ReAct 总超时 240s 兜底整体，
     * 单轮裁决放宽到 60s 不会突破总预算（超时即降级 DONE，不连锁新调用）。
     */
    private static final int VERDICT_TIMEOUT_SECONDS = 60;

    private final KilacraftAI plugin;

    public VerdictService(KilacraftAI plugin) {
        this.plugin = plugin;
    }

    /**
     * 对一轮执行结果发起裁决调用。
     *
     * @param summary   本轮执行结果摘要（取 userMessage 与 results）
     * @param round     当前轮次（从 1 开始）
     * @param maxRounds 最大轮次
     * @param player    发起玩家（用于思考门控/inFlight 注册/下线取消；画像经 buildDynamicContext VERDICT 短路跳过）
     * @return 裁决结果；任何异常降级为 DONE
     */
    public CompletableFuture<ExecutionVerdict> verdict(AnalysisSummary summary, int round, int maxRounds, @Nullable Player player, long sessionId) {

        LLMProvider provider = plugin.getLlmManager().getCurrentProvider();
        if (provider == null) {
            PluginLoggerUtil.warn("裁决", I18nService.tr("LLM Provider 未初始化，裁决降级为 DONE"));
            return CompletableFuture.completedFuture(doneFallback());
        }

        String systemPrompt = plugin.getConfigManager().getVerdictPrompt();
        if (systemPrompt == null || systemPrompt.isBlank()) {
            PluginLoggerUtil.warn("裁决", I18nService.tr("裁决提示词未配置，降级为 DONE"));
            return CompletableFuture.completedFuture(doneFallback());
        }

        UUID playerId = player != null ? player.getUniqueId() : null;
        String playerName = player != null ? player.getName() : "verdict";
        String userContent = buildVerdictUserContent(summary, round, maxRounds);
        PluginLoggerUtil.debug("裁决", "第 {}/{} 轮裁决调用开始", round, maxRounds);
        PluginLoggerUtil.debug("裁决", "裁决输入:\n{}", userContent);

        CompletableFuture<String> responseFuture = new CompletableFuture<>();
        AIResponseHandler handler = new AIResponseHandler() {
            @Override
            public UUID getPlayerId() {
                return playerId;
            }

            @Override
            public long getSessionId() {
                return sessionId;
            }

            @Override
            public String getPlayerName() {
                return playerName;
            }

            @Override
            public void showResponse(String response) {
                responseFuture.complete(response);
            }

            @Override
            public void showStreamChunk(String chunk, String currentMessage) {
            }

            @Override
            public void handleError(String errorMessage) {
                responseFuture.completeExceptionally(new RuntimeException(I18nService.tr("裁决调用请求失败")));
            }

            @Override
            public boolean isStreamOutputEnabled() {
                return false;
            }
        };

        // 生命周期钩子：裁决开始
        LifecycleHookRegistry.getInstance().fireVerdictStart(new VerdictEvent(playerId, sessionId, round, maxRounds, summary, null));

        // 保留 LLM future 挂 whenComplete 兜底：静默取消（STOP）时 showResponse/handleError 都不触发，
        // 若不观察 future，responseFuture 只能靠 orTimeout 空挂——观察后取消立即以异常完成，不空挂
        CompletableFuture<String> llmFuture = provider.processRequestWithCustomSystemPrompt(userContent, player, null, handler, systemPrompt, false, true, true, CacheCallTypeEnum.VERDICT);
        if (llmFuture != null) {
            llmFuture.whenComplete((result, throwable) -> {
                if (responseFuture.isDone()) {
                    return;
                }
                if (throwable != null) {
                    responseFuture.completeExceptionally(throwable);
                } else if (result != null && LLMResponseUtil.isErrorResponse(result)) {
                    // 静默取消（STOP）返回 §cstopped 错误串——识别并快速降级，不空挂
                    responseFuture.completeExceptionally(new RuntimeException(result));
                }
            });
        }

        return responseFuture.orTimeout(VERDICT_TIMEOUT_SECONDS, TimeUnit.SECONDS).thenApply(this::parseVerdict).exceptionally(ex -> {
            Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
            // 超时单列：裁决开启思考模式时 20s 明显不够（思考型裁决常见 15-40s+），
            // 超时降级文案面向玩家可读，与普通异常区分便于排查
            if (cause instanceof TimeoutException) {
                PluginLoggerUtil.warn("裁决", I18nService.tr("裁决超时（{} 秒上限），降级为 DONE", VERDICT_TIMEOUT_SECONDS));
                return doneFallback();
            }
            PluginLoggerUtil.warn("裁决", I18nService.tr("裁决调用失败，降级为 DONE: {}"), cause.getMessage() != null ? cause.getMessage() : cause.getClass().getSimpleName());
            return doneFallback();
        }).thenApply(verdict -> {
            // 生命周期钩子：裁决完成（含降级）
            LifecycleHookRegistry.getInstance().fireVerdictComplete(new VerdictEvent(playerId, sessionId, round, maxRounds, summary, verdict));
            return verdict;
        });
    }

    /**
     * 组装裁决调用的 user 消息——含当前时间、玩家原始问题、跨轮累积的步骤结果
     * （stepId + skill.action(实参) + 轮次 + 状态 + 内容 + 预算内证据）。
     */
    private String buildVerdictUserContent(AnalysisSummary summary, int round, int maxRounds) {
        StringBuilder sb = new StringBuilder();
        // 当前时间：时间敏感结果（"昨天""本月"等）的语义判定需要时间锚点；
        // 放 user 层不触碰 system 前缀缓存。画像/实时状态仍按 buildDynamicContext 短路隔离。
        sb.append(I18nService.tr("【当前时间（系统自动注入）】")).append(I18nService.getCurrentTimeString()).append("\n\n");
        sb.append(I18nService.tr("[玩家原始问题]")).append("\n");
        sb.append(summary.getUserMessage()).append("\n\n");
        sb.append(I18nService.tr("[本轮结果]")).append("\n");
        List<AnalysisSummary.StepResult> results = summary.getResults();
        // 全局证据预算一次分配（与二次分析 [执行结果] 同一治理），按步骤序追加
        int[] evidenceShares = EvidenceBudget.allocateShares(results.stream().map(AnalysisSummary.StepResult::evidence).toList());
        for (int i = 0; i < results.size(); i++) {
            AnalysisSummary.StepResult result = results.get(i);
            sb.append("- ");
            if (result.stepId() != null) {
                sb.append(result.stepId());
            }
            if (result.skill() != null && result.action() != null) {
                // 步骤实参（输入参数，非执行结果 data）：裁决构造 entityOverrides 的唯一合法参数名来源
                sb.append(" ").append(result.skill()).append(".").append(result.action());
                if (result.entities() != null && !result.entities().isEmpty()) {
                    sb.append("(").append(result.entities().entrySet().stream().map(e -> e.getKey() + "=" + e.getValue()).collect(Collectors.joining(", "))).append(")");
                }
            }
            if (result.round() != null) {
                sb.append(" ").append(I18nService.tr("[第 {} 轮]", result.round()));
            }
            sb.append(": ").append(SkillResultFormatter.toLlmText(result.status(), result.message())).append("\n");
            EvidenceBudget.appendStepEvidence(sb, result.evidence(), evidenceShares[i]);
        }
        sb.append("\n").append(I18nService.tr("[当前轮次]")).append(" ").append(I18nService.tr("第 {} / {} 轮", round, maxRounds));
        return sb.toString();
    }

    private ExecutionVerdict parseVerdict(String response) {
        if (response == null || response.isBlank() || LLMResponseUtil.isErrorResponse(response)) {
            return doneFallback();
        }
        String json = extractJson(response);
        try {
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            String mode = obj.has("mode") ? obj.get("mode").getAsString() : "DONE";
            String reasoning = obj.has("reasoning") && !obj.get("reasoning").isJsonNull() ? obj.get("reasoning").getAsString() : "";
            List<String> committed = parseCommitted(obj);

            ExecutionVerdict.VerdictMode verdictMode;
            try {
                // trim 容忍 LLM 输出尾随空格（"RETRY "），否则一次空格就降级 DONE 收尾
                verdictMode = ExecutionVerdict.VerdictMode.valueOf(mode.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                PluginLoggerUtil.debug("裁决", I18nService.tr("裁决降级为 DONE: 未知 mode {}"), mode);
                return new ExecutionVerdict(ExecutionVerdict.VerdictMode.DONE, reasoning, List.of(), committed);
            }

            List<ExecutionVerdict.RerunInstruction> reruns = (verdictMode == ExecutionVerdict.VerdictMode.RETRY) ? parseReruns(obj) : List.of();

            PluginLoggerUtil.debug("裁决", I18nService.tr("裁决结果: {}, committed {} 步", verdictMode, committed.size()));
            return new ExecutionVerdict(verdictMode, reasoning, reruns, committed);
        } catch (Exception e) {
            PluginLoggerUtil.debug("裁决", I18nService.tr("裁决 JSON 解析失败，降级为 DONE: {}"), e.getMessage());
            return doneFallback();
        }
    }

    private List<String> parseCommitted(JsonObject obj) {
        if (!obj.has("committed") || obj.get("committed").isJsonNull()) {
            return List.of();
        }
        // 容忍 LLM 输出字符串形态（"committed": "step_0"）——按单元素列表接受，
        // 否则不可逆操作固化被静默丢弃，后续轮可能重复执行
        if (obj.get("committed").isJsonPrimitive()) {
            String single = obj.get("committed").getAsString();
            return single.isEmpty() ? List.of() : List.of(single);
        }
        if (!obj.get("committed").isJsonArray()) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        for (JsonElement e : obj.getAsJsonArray("committed")) {
            if (!e.isJsonNull()) {
                result.add(e.getAsString());
            }
        }
        return result;
    }

    private List<ExecutionVerdict.RerunInstruction> parseReruns(JsonObject obj) {
        if (!obj.has("reruns") || obj.get("reruns").isJsonNull()) {
            return List.of();
        }
        List<ExecutionVerdict.RerunInstruction> reruns = new ArrayList<>();
        for (JsonElement element : obj.getAsJsonArray("reruns")) {
            if (!element.isJsonObject()) {
                continue;
            }
            JsonObject r = element.getAsJsonObject();
            try {
                String newStepId = r.has("newStepId") ? r.get("newStepId").getAsString() : "";
                String originStepId = r.has("originStepId") ? r.get("originStepId").getAsString() : "";
                Map<String, String> overrides = new HashMap<>();
                if (r.has("entityOverrides") && r.get("entityOverrides").isJsonObject()) {
                    for (Map.Entry<String, JsonElement> entry : r.getAsJsonObject("entityOverrides").entrySet()) {
                        if (!entry.getValue().isJsonNull()) {
                            overrides.put(entry.getKey(), entry.getValue().getAsString());
                        }
                    }
                }
                String reason = r.has("reason") ? r.get("reason").getAsString() : "";
                reruns.add(new ExecutionVerdict.RerunInstruction(newStepId, originStepId, overrides, reason));
            } catch (Exception e) {
                // 单条 rerun 解析失败（如 entityOverrides 嵌套对象）→ 跳过该条，不炸整轮
                PluginLoggerUtil.debug("裁决", I18nService.tr("裁决 rerun 单条解析失败，跳过: {}"), e.getMessage());
            }
        }
        return reruns;
    }

    /**
     * 从可能含 markdown 围栏或多余文本的响应中提取最外层 JSON 对象。
     */
    private String extractJson(String raw) {
        String trimmed = raw.trim();
        if (trimmed.startsWith("```")) {
            int firstNewline = trimmed.indexOf('\n');
            if (firstNewline > 0) {
                trimmed = trimmed.substring(firstNewline + 1);
            }
            int lastFence = trimmed.lastIndexOf("```");
            if (lastFence > 0) {
                trimmed = trimmed.substring(0, lastFence);
            }
            trimmed = trimmed.trim();
        }
        int start = trimmed.indexOf('{');
        int end = trimmed.lastIndexOf('}');
        if (start >= 0 && end > start) {
            return trimmed.substring(start, end + 1);
        }
        return trimmed;
    }

    /**
     * 降级兜底 verdict（DONE）。reasoning 置空而非填充降级文案——降级文案会经
     * [裁决说明] 注入二次分析提示词，污染下游（二次分析困惑于该内部术语、浪费 token）；
     * 降级原因由服务端日志记录即可，对下游按「无裁决思考的 DONE」呈现。
     */
    private static ExecutionVerdict doneFallback() {
        return new ExecutionVerdict(ExecutionVerdict.VerdictMode.DONE, null, List.of(), List.of());
    }
}
