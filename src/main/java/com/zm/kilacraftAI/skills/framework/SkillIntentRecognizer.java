package com.zm.kilacraftAI.skills.framework;

import com.google.gson.Gson;
import com.google.gson.JsonIOException;
import com.google.gson.JsonObject;
import com.google.gson.JsonSyntaxException;
import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.enums.CacheCallTypeEnum;
import com.zm.kilacraftAI.common.util.JsonSafeGetUtil;
import com.zm.kilacraftAI.common.util.LLMResponseUtil;
import com.zm.kilacraftAI.common.util.LogSnippetUtil;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.config.ConfigManager;
import com.zm.kilacraftAI.config.IntentPromptConfigManager;
import com.zm.kilacraftAI.handler.AIResponseHandler;
import com.zm.kilacraftAI.i18n.I18nService;
import com.zm.kilacraftAI.i18n.LanguageProfile;
import com.zm.kilacraftAI.i18n.LanguageRegistry;
import com.zm.kilacraftAI.llm.LLMProvider;
import com.zm.kilacraftAI.service.conversation.ConversationManager;
import com.zm.kilacraftAI.skills.framework.lifecycle.LifecycleHookRegistry;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.RequestLifecycleEvents.RecognitionEvent;
import com.zm.kilacraftAI.skills.framework.resume.PendingAction;
import com.zm.kilacraftAI.skills.framework.resume.PendingResume;
import com.zm.kilacraftAI.skills.framework.task.TaskPlan;
import com.zm.kilacraftAI.skills.framework.task.TaskStep;
import org.bukkit.entity.Player;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Pattern;

/**
 * 技能意图识别器 - 使用 LLM 识别用户意图
 * <p>
 * 两阶段识别：Phase 1 选 Skill，Phase 2 选 action 并提取参数；另含关键词短路分类与 REPLAN 重跑。
 *
 * @author Zm_Mmm
 * @since 2026-03-31
 */
public class SkillIntentRecognizer {

    private final KilacraftAI plugin = KilacraftAI.getInstance();
    private final ConfigManager configManager;
    private final IntentPromptConfigManager promptConfigManager;
    private final Gson gson;
    private final SkillManager skillManager;

    /**
     * Phase 1：构建精简 Skill 描述（仅 name + description，无 action/hints）
     *
     * @param caller 调用者（Player），null 表示控制台（控制台视为拥有所有权限）
     * @return 精简技能描述文本
     */
    private String buildPhase1SkillDescription(Player caller) {
        StringBuilder sb = new StringBuilder();
        int index = 1;
        for (Skill skill : skillManager.getAvailableSkills(caller)) {
            // 实现了 CallerDescriptionProvider 的 Skill 可按调用者权限定制描述（如 CommandSkill 注入命令摘要）
            String description = skill instanceof CallerDescriptionProvider cdp ? cdp.getCallerDescription(caller) : skill.getDescription();
            sb.append(index++).append(". ").append(skill.getName()).append(" - ").append(description).append("\n");
        }
        return sb.toString();
    }

    /**
     * Phase 2：构建过滤后的完整 Skill 描述（仅选中 Skill 的全量信息）
     *
     * @param caller             调用者（Player），null 表示控制台
     * @param selectedSkillNames Phase 1 选中的 Skill 名称集合
     * @return 过滤后的完整技能描述文本
     */
    private String buildPhase2SkillDescription(Player caller, Set<String> selectedSkillNames) {
        StringBuilder sb = new StringBuilder();
        int index = 1;
        // getAvailableSkills 已做权限预检，此处仅按选中集合过滤
        for (Skill skill : skillManager.getAvailableSkills(caller)) {
            if (!selectedSkillNames.contains(skill.getName())) continue;

            sb.append(index++).append(". ").append(skill.getName()).append(" - ").append(skill.getDescription()).append("\n");

            if (!skill.getActions().isEmpty()) {
                sb.append(I18nService.tr("可用动作：")).append("\n");
                for (Map.Entry<String, String> entry : skill.getActions().entrySet()) {
                    sb.append("    - ").append(entry.getKey()).append(": ").append(entry.getValue()).append("\n");
                }
            }

            if (!skill.getHints().isEmpty()) {
                sb.append(I18nService.tr("提示：")).append("\n");
                for (String hint : skill.getHints()) {
                    sb.append("    - ").append(hint).append("\n");
                }
            }

            if (skill instanceof DynamicContextProvider dcp) {
                String dynCtx = dcp.getDynamicContext(caller);
                if (dynCtx != null && !dynCtx.isBlank()) {
                    sb.append(dynCtx).append("\n");
                }
            }
        }

        return sb.toString();
    }

    /**
     * 解析 Phase 1 响应 → 提取 skill_names 集合
     * 包含 Skill 名称校验，过滤不存在的名称并记录警告日志
     *
     * @param response Phase 1 LLM 响应文本
     * @return 选中的 Skill 名称集合（空集合表示无效意图）
     */
    private Set<String> parsePhase1Response(String response) {
        // Provider 错误响应（HTTP/异常/空响应）以 §c 开头，真实原因已由 handleError 的 WARN 覆盖。
        // 直接判为非技能请求优雅回退，避免误导性的"JSON 解析失败"日志。
        if (LLMResponseUtil.isErrorResponse(response)) {
            return Collections.emptySet();
        }
        try {
            String jsonStr = extractJson(response);
            if (jsonStr == null) return Collections.emptySet();

            JsonObject json;
            try {
                json = gson.fromJson(jsonStr, JsonObject.class);
            } catch (Exception parseError) {
                // LLM 生成嵌套 JSON 时常见错误：缺少闭合 }
                String repaired = JsonSafeGetUtil.repairJsonBraces(jsonStr);
                if (!repaired.equals(jsonStr)) {
                    try {
                        json = gson.fromJson(repaired, JsonObject.class);
                        PluginLoggerUtil.debug("意图识别", "JSON 自动修复成功");
                    } catch (Exception ignored) {
                        throw parseError;
                    }
                } else {
                    throw parseError;
                }
            }
            if (json == null) return Collections.emptySet();

            // {"skill_names": null} → 无效意图
            if (!json.has("skill_names") || json.get("skill_names").isJsonNull()) {
                return Collections.emptySet();
            }

            Set<String> result = new HashSet<>();
            for (var element : json.getAsJsonArray("skill_names")) {
                String name = element.getAsString();
                if (isValidSkillName(name)) {
                    result.add(name);
                } else {
                    PluginLoggerUtil.debug("意图识别", "Phase 1 返回了不存在的技能名称: {}，已忽略", name);
                }
            }
            return result;
        } catch (JsonSyntaxException | JsonIOException e) {
            // 真实解析失败（自动修复后仍失败）→ 升级 WARN，附原始响应片段方便定位，无需开 debug 即可见
            PluginLoggerUtil.warn("意图识别", "Phase 1 JSON 解析失败: {}。原始响应: {}", e.getMessage(), LogSnippetUtil.truncateForLog(response, 150));
            return Collections.emptySet();
        } catch (RuntimeException e) {
            // Gson 解析异常已在上方单独捕获，能走到这里的 RuntimeException 多为代码缺陷（如 NPE）。
            // 记录完整堆栈以便定位，同时保持原有降级语义（空集合 → 回退普通对话）。
            PluginLoggerUtil.error("意图识别", "Phase 1 意外异常", e);
            return Collections.emptySet();
        }
    }

    public SkillIntentRecognizer(ConfigManager configManager, IntentPromptConfigManager promptConfigManager, SkillManager skillManager) {
        this.configManager = configManager;
        this.promptConfigManager = promptConfigManager;
        this.gson = new Gson();
        this.skillManager = skillManager;
    }

    /**
     * 识别用户意图（两阶段：Phase 1 Skill 分类 → Phase 2 Action 选择 + 参数提取）
     *
     * @param userInput 用户输入
     * @param history   对话历史（用于上下文理解，可选）
     * @param caller    调用者（Player），用于权限预检过滤 Skill 描述；
     *                  null 表示控制台。意图识别不注入玩家画像/实时状态（见 GenericLLMProvider.buildDynamicContext）
     * @return 识别结果（TaskPlan，异步）
     */
    public CompletableFuture<TaskPlan> recognizeIntent(String userInput, Deque<ConversationManager.Message> history, Player caller, long sessionId) {
        if (configManager == null) {
            return CompletableFuture.completedFuture(null);
        }

        // 每次都获取最新的实例
        LLMProvider llmProvider = plugin.getLlmManager().getCurrentProvider();
        if (llmProvider == null) {
            return CompletableFuture.completedFuture(null);
        }

        // 生命周期钩子：意图识别开始
        if (caller != null) {
            LifecycleHookRegistry.getInstance().fireRecognitionStart(new RecognitionEvent(caller.getUniqueId(), sessionId, userInput, null, false));
        }

        // 构建用户提示词（对话历史走 messages 数组，不拼进文本）
        String userPrompt = buildUserPrompt(userInput);
        // 历史快照（截断到配置轮数），作为 messages 数组注入 Phase1/Phase2
        Deque<ConversationManager.Message> recentHistory = snapshotRecentHistory(history);

        // 静默 Handler：意图识别不向玩家输出
        AIResponseHandler handler = buildSilentHandler("意图识别", caller != null ? caller.getUniqueId() : null, sessionId);

        // Phase 1：Skill 分类（关闭知识检索）
        String phase1Skills = buildPhase1SkillDescription(caller);
        // system 保持纯静态（角色定义+技能列表末尾）；意图识别不注入画像/实时状态（buildDynamicContext 按场景短路）
        PluginLoggerUtil.debug("意图识别", "Phase 1 Skill 分类开始");

        return llmProvider.processRequestWithCustomSystemPrompt(userPrompt, caller, recentHistory, handler, promptConfigManager.buildPhase1SystemPrompt(phase1Skills), false, true, true, CacheCallTypeEnum.INTENT_PHASE1).thenCompose(phase1Response -> {
            Set<String> selectedSkills = parsePhase1Response(phase1Response);

            // 快速路径：无效意图，不调 Phase 2
            if (selectedSkills.isEmpty()) {
                PluginLoggerUtil.debug("意图识别", "Phase 1 判定为非技能请求");
                return CompletableFuture.completedFuture(TaskPlan.createInvalid(I18nService.tr("非技能请求"), false, null));
            }

            // Phase 2：Action 选择 + 参数提取（开启知识检索；注入当前时间供相对日期换算绝对日期）
            String phase2Skills = buildPhase2SkillDescription(caller, selectedSkills);

            PluginLoggerUtil.debug("意图识别", "Phase 2 开始，选中技能: {}", selectedSkills);

            return llmProvider.processRequestWithCustomSystemPrompt(buildUserPromptWithDate(userInput, null), caller, recentHistory, handler, promptConfigManager.buildSystemPrompt(phase2Skills, selectedSkills), true, true, true, CacheCallTypeEnum.INTENT_PHASE2).thenApply(phase2Response -> {
                PluginLoggerUtil.debug("意图识别", "Phase 2 完成");
                return parseIntentFromResponse(phase2Response);
            });
        });
    }

    /**
     * REPLAN 重跑意图识别：与 {@link #recognizeIntent} 同构，额外在 user 端注入前轮尝试记录
     * （前轮步骤 skill/action/结果摘要 + 裁决失败原因），让 LLM 知道哪些路径已试过、避免重选。
     * 附加上下文注入在"请分析"截断标记之后，不污染知识库检索词。
     *
     * @param attemptRecord 前轮尝试记录（BatchReActLoop.buildAttemptRecord 构建）
     */
    public CompletableFuture<TaskPlan> recognizeIntentWithRetry(String userInput, Deque<ConversationManager.Message> history, Player caller, String attemptRecord, long sessionId) {
        if (configManager == null) {
            return CompletableFuture.completedFuture(null);
        }

        LLMProvider llmProvider = plugin.getLlmManager().getCurrentProvider();
        if (llmProvider == null) {
            return CompletableFuture.completedFuture(null);
        }

        String userPrompt = buildUserPrompt(userInput, attemptRecord);
        Deque<ConversationManager.Message> recentHistory = snapshotRecentHistory(history);
        AIResponseHandler handler = buildSilentHandler("意图识别重跑", caller != null ? caller.getUniqueId() : null, sessionId);

        String phase1Skills = buildPhase1SkillDescription(caller);

        return llmProvider.processRequestWithCustomSystemPrompt(userPrompt, caller, recentHistory, handler, promptConfigManager.buildPhase1SystemPrompt(phase1Skills), false, true, true, CacheCallTypeEnum.INTENT_PHASE1).thenCompose(phase1Response -> {
            Set<String> selectedSkills = parsePhase1Response(phase1Response);
            if (selectedSkills.isEmpty()) {
                PluginLoggerUtil.debug("意图识别", "重跑 Phase 1 判定为非技能请求");
                return CompletableFuture.completedFuture(TaskPlan.createInvalid(I18nService.tr("非技能请求"), false, null));
            }

            String phase2Skills = buildPhase2SkillDescription(caller, selectedSkills);
            return llmProvider.processRequestWithCustomSystemPrompt(buildUserPromptWithDate(userInput, attemptRecord), caller, recentHistory, handler, promptConfigManager.buildSystemPrompt(phase2Skills, selectedSkills), true, true, true, CacheCallTypeEnum.INTENT_PHASE2).thenApply(phase2Response -> {
                PluginLoggerUtil.debug("意图识别", "重跑 Phase 2 完成");
                return parseIntentFromResponse(phase2Response);
            });
        });
    }

    /**
     * 构建静默响应处理器：后台 LLM 调用（意图识别等）专用，不向玩家输出，仅 debug 日志。
     * logLabel 日志标识（同时作为 getPlayerName 返回值），返回静默处理器。
     * <p>playerId 传入真实 UUID（注册 inFlightCalls 可被取消），但 countsToBudget()=false
     * 不计入玩家预算（意图识别属物理隔离内部步骤）。</p>
     */
    private AIResponseHandler buildSilentHandler(String logLabel, UUID playerId, long sessionId) {
        return new AIResponseHandler() {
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
                return logLabel;
            }

            @Override
            public void showResponse(String response) {
                PluginLoggerUtil.debug("意图识别", "{} 结果: {}", I18nService.tr(logLabel), response);
            }

            @Override
            public void showStreamChunk(String chunk, String currentMessage) {
            }

            @Override
            public void handleError(String errorMessage) {
                PluginLoggerUtil.debug("意图识别", "{} 错误: {}", I18nService.tr(logLabel), errorMessage);
            }

            @Override
            public boolean isStreamOutputEnabled() {
                return false;
            }

            @Override
            public boolean countsToBudget() {
                return false;
            }
        };
    }

    /**
     * 强制技能意图识别：跳过 Phase1 分类，对指定技能跑 Phase2（动作选择 + 参数提取）。
     * 用于 /kila run 命令——玩家显式指定技能，绕过 Phase1 的不确定性。
     * 仅当目标技能在调用者的可用集合内时执行，与 /kila skills 列举、聊天触发同源。
     * 返回 TaskPlan（1 步或多步）。Phase2 提示词只暴露强制技能，产生的步骤必属该技能，
     * 由调用方交 TaskExecutor 执行。
     * userInput       玩家输入（参数提取来源）
     * history         对话历史（可选，用于上下文理解）
     * caller          调用者（玩家名经 Provider 注入）
     * forcedSkillName 强制的技能名
     * 返回 TaskPlan；技能不存在/无权限/LLM 不可用/解析失败返回 null。
     */
    public CompletableFuture<TaskPlan> recognizeForcedSkill(String userInput, Deque<ConversationManager.Message> history, Player caller, String forcedSkillName, long sessionId) {
        if (configManager == null || forcedSkillName == null) {
            return CompletableFuture.completedFuture(null);
        }
        // 校验技能在调用者可用集合内（与 skills 列举/聊天触发同源）
        boolean permitted = false;
        for (Skill skill : skillManager.getAvailableSkills(caller)) {
            if (forcedSkillName.equals(skill.getName())) {
                permitted = true;
                break;
            }
        }
        if (!permitted) {
            return CompletableFuture.completedFuture(null);
        }

        LLMProvider llmProvider = plugin.getLlmManager().getCurrentProvider();
        if (llmProvider == null) {
            return CompletableFuture.completedFuture(null);
        }

        String userPrompt = buildUserPrompt(userInput);
        Deque<ConversationManager.Message> recentHistory = snapshotRecentHistory(history);
        Set<String> selected = Set.of(forcedSkillName);
        String phase2Skills = buildPhase2SkillDescription(caller, selected);

        PluginLoggerUtil.debug("意图识别", "强制技能 Phase 2 开始：{}", forcedSkillName);

        return llmProvider.processRequestWithCustomSystemPrompt(userPrompt, caller, recentHistory, buildSilentHandler("强制技能识别", caller != null ? caller.getUniqueId() : null, sessionId), promptConfigManager.buildSystemPrompt(phase2Skills, selected), true, true, true, CacheCallTypeEnum.INTENT_PHASE2).thenApply(response -> {
            TaskPlan parsed = parseIntentFromResponse(response);
            if (parsed.isValid()) {
                return parsed;
            }
            PluginLoggerUtil.debug("意图识别", "强制技能 {} Phase 2 未返回有效意图", forcedSkillName);
            return null;
        });
    }

    /**
     * 待确认续体恢复分类。先做关键词短路（免 LLM），命中确认/取消直接返回；
     * 歧义或补值回复走单次 LLM 分类。返回 null 表示与待确认操作无关，由调用方落回正常意图识别。
     *
     * @param userInput 玩家本轮原始输入
     * @param slot      活跃续体
     * @param caller    调用者（Player），用于注入运行时上下文，null 表示控制台
     * @return 恢复动作，或 null（无关 / 解析失败）
     */
    public CompletableFuture<PendingAction> classifyPendingResponse(String userInput, PendingResume slot, Player caller, long sessionId) {
        if (slot == null) {
            return CompletableFuture.completedFuture(null);
        }
        // 关键词短路：明显的确认/取消词直接分类，免 LLM 调用
        PendingAction keywordMatch = classifyByKeyword(userInput, LanguageRegistry.current());
        if (keywordMatch != null) {
            PluginLoggerUtil.debug("意图识别", "待确认续体关键词短路：{} → {}", userInput, keywordMatch.getType());
            return CompletableFuture.completedFuture(keywordMatch);
        }
        LLMProvider llmProvider = plugin.getLlmManager().getCurrentProvider();
        if (llmProvider == null) {
            return CompletableFuture.completedFuture(null);
        }

        // system 保持纯静态（分类契约）；每请求变化的待处理操作描述拼入 user 消息，作为玩家本轮回复的前置上下文
        String systemPrompt = promptConfigManager.getPendingClassifyPrompt();
        String pendingOpContext = promptConfigManager.buildPendingOpContext(slot.getSkillName(), slot.getAction(), slot.getMessage());
        String userContent = pendingOpContext + "\n" + I18nService.tr("玩家本轮回复：") + userInput;
        AIResponseHandler handler = buildSilentHandler("待确认续体分类", caller != null ? caller.getUniqueId() : null, sessionId);

        PluginLoggerUtil.debug("意图识别", "待确认续体分类开始：{}.{}", slot.getSkillName(), slot.getAction());

        return llmProvider.processRequestWithCustomSystemPrompt(userContent, caller, null, handler, systemPrompt, false, true, true, CacheCallTypeEnum.PENDING_RESUME).thenApply(this::parsePendingAction);
    }

    /**
     * 中文肯定词
     */
    private static final Set<String> AFFIRM_ZH = Set.of("确认", "确定", "是", "好", "好的", "对", "行", "可以", "没问题", "嗯", "执行", "就这样", "转吧", "同意");
    /**
     * 中文取消词（放弃）
     */
    private static final Set<String> CANCEL_ZH = Set.of("取消", "算了", "不要了", "放弃", "不用了", "作废", "不转了", "不买了", "不要", "别转了");
    /**
     * 英文肯定词
     */
    private static final Set<String> AFFIRM_EN = Set.of("yes", "ok", "okay", "confirm", "confirmed", "sure", "yeah", "yep", "do it", "go ahead", "affirmative", "proceed");
    /**
     * 英文取消词
     */
    private static final Set<String> CANCEL_EN = Set.of("cancel", "no", "nope", "never mind", "nevermind", "abort", "stop", "forget it", "don't", "do not");

    /**
     * 前导填充噪声（emmm/呃/啊/那个…）。不含"嗯"——"嗯"本身是肯定关键词。
     */
    private static final Pattern LEADING_NOISE = Pattern.compile("^(?:m+|em+|呃+|啊+|哦+|那个|那么|就)+", Pattern.CASE_INSENSITIVE);
    /**
     * 结尾标点（第一遍剥离，不含语气词——避免破坏"好的/算了"等已收录带尾词）
     */
    private static final Pattern TRAILING_PUNCT = Pattern.compile("[!！。？?~\\s]+$");
    /**
     * 结尾语气词（第二遍剥离：吧/了/的/啊…），用于"确认吧/确认了"等命中 base 词
     */
    private static final Pattern TRAILING_PARTICLE = Pattern.compile("[吧了的啊呢哦啦哟哈呀呗]+$");

    /**
     * 关键词短路分类：明显的确认/取消词直接判定，免 LLM。按 zh 选词集，整句精确匹配（避免"不确认"误判）。
     * 补值类回复（如"转300"）返回 null，由调用方走 LLM。zh 由调用方从 configManager 传入。
     *
     * @param userInput 玩家原始输入
     * @param zh        是否中文词集
     * @return CONFIRM / CANCEL，或 null（需走 LLM）
     */
    static PendingAction classifyByKeyword(String userInput, LanguageProfile profile) {
        return classifyByKeyword(userInput, profile.sourceLanguage());
    }

    static PendingAction classifyByKeyword(String userInput, boolean zh) {
        if (userInput == null || userInput.isBlank()) {
            return null;
        }
        Set<String> affirm = zh ? AFFIRM_ZH : AFFIRM_EN;
        Set<String> cancel = zh ? CANCEL_ZH : CANCEL_EN;

        // 归一化：小写 + 剥离前导填充 + 结尾标点
        String n = userInput.trim().toLowerCase();
        n = LEADING_NOISE.matcher(n).replaceFirst("");
        n = TRAILING_PUNCT.matcher(n).replaceAll("").trim();
        if (n.isEmpty()) {
            return null;
        }
        // 第一遍：原样匹配（覆盖 好的/算了 等已收录带尾形式）
        PendingAction first = matchKeyword(n, affirm, cancel);
        if (first != null) {
            return first;
        }
        // 第二遍：剥离结尾语气词后再匹配（覆盖 确认吧/确认了 → 确认）
        String stripped = TRAILING_PARTICLE.matcher(n).replaceAll("");
        if (!stripped.isEmpty() && !stripped.equals(n)) {
            return matchKeyword(stripped, affirm, cancel);
        }
        return null;
    }

    private static PendingAction matchKeyword(String n, Set<String> affirm, Set<String> cancel) {
        if (affirm.contains(n)) {
            return PendingAction.confirm();
        }
        if (cancel.contains(n)) {
            return PendingAction.cancel();
        }
        return null;
    }

    /**
     * 解析待确认续体分类响应。
     *
     * @param response LLM 响应文本
     * @return 恢复动作，或 null（none / 解析失败）
     */
    PendingAction parsePendingAction(String response) {
        // Provider 错误响应以 §c 开头，真实原因已由 handleError 的 WARN 覆盖；返回 null 落回正常识别。
        if (LLMResponseUtil.isErrorResponse(response)) {
            return null;
        }
        try {
            String jsonStr = extractJson(response);
            if (jsonStr == null) return null;

            JsonObject json;
            try {
                json = gson.fromJson(jsonStr, JsonObject.class);
            } catch (Exception parseError) {
                String repaired = JsonSafeGetUtil.repairJsonBraces(jsonStr);
                try {
                    json = !repaired.equals(jsonStr) ? gson.fromJson(repaired, JsonObject.class) : null;
                } catch (Exception ignored) {
                    json = null;
                }
            }

            if (json == null || !json.has("pending_action") || json.get("pending_action").isJsonNull()) {
                return null;
            }
            String action = json.get("pending_action").getAsString();
            return switch (action) {
                case "confirm" -> PendingAction.confirm();
                case "cancel" -> PendingAction.cancel();
                case "respond" -> PendingAction.respond(extractEntities(json));
                default -> null; // "none" 或未知 → 无关，落回正常识别
            };
        } catch (RuntimeException e) {
            // 真实解析失败（自动修复后仍失败）→ 升级 WARN，附原始响应片段方便定位
            // 动态内容 + 异常：先 tr() 翻译模板，再传 throwable 重载（否则 throwable 会被当作 {} 参数丢堆栈）
            PluginLoggerUtil.warn("意图识别", I18nService.tr("待确认续体分类解析失败：{}。原始响应: {}", e.getMessage(), LogSnippetUtil.truncateForLog(response, 150)), e);
            return null;
        }
    }

    /**
     * 构建用户提示词（当前输入 + 指令）。
     */
    public static String buildUserPrompt(String userInput) {
        return buildUserPrompt(userInput, null);
    }

    /**
     * 构建用户提示词（当前输入 + 指令 + 可选附加上下文）。
     *
     * <p>extraContext（如 REPLAN 的前轮尝试记录）注入在"请分析"指令<strong>之后</strong>——
     * 知识库检索词提取（extractSearchQuery）以"请分析"/空行为截断标记，附加上下文落在标记后
     * 不会污染检索词（检索词只来自玩家原始输入）。</p>
     */
    public static String buildUserPrompt(String userInput, String extraContext) {
        StringBuilder sb = new StringBuilder();
        sb.append(I18nService.tr("[当前输入]\n")).append(I18nService.tr("用户说：")).append(userInput).append("\n\n");
        sb.append(I18nService.tr("请根据系统提示词中的规则分析用户意图，输出对应的 JSON 识别结果。"));
        if (extraContext != null && !extraContext.isEmpty()) {
            sb.append("\n\n").append(I18nService.tr("[附加上下文 - 前轮执行情况，供你参考，不影响你的识别职责]")).append("\n").append(extraContext);
        }
        return sb.toString();
    }

    /**
     * 构建 Phase 2 用户提示词（在 {@link #buildUserPrompt(String, String)} 基础上注入当前时间）。
     *
     * <p>时间注入在 user 层——system 保持纯静态，上下文缓存前缀不受影响（时间一天一变，
     * 同一天所有玩家共享同一时间行）。日历日期非画像/实时状态，不诱导倾向性选择，
     * 仅作为相对日期（"昨天""这个月1号"）换算绝对日期的锚点——时间敏感技能
     * （如 web_search）描述要求 query 拼绝对日期，Phase 1 只选技能无需此锚点。</p>
     */
    public static String buildUserPromptWithDate(String userInput, String extraContext) {
        return buildUserPromptWithDate(userInput, extraContext, I18nService.getCurrentTimeString());
    }

    /**
     * 同上，时间字符串由调用方注入。
     */
    public static String buildUserPromptWithDate(String userInput, String extraContext, String currentTime) {
        return I18nService.tr("【当前时间（系统自动注入）】") + currentTime + "\n\n" + buildUserPrompt(userInput, extraContext);
    }

    /**
     * 浅拷贝 history 快照并按意图识别配置轮数裁剪，供 Provider 作为 messages 数组注入。
     * <p>Message 字段不可变，浅拷贝即深拷贝语义；裁剪不影响调用方的原始队列。</p>
     */
    private Deque<ConversationManager.Message> snapshotRecentHistory(Deque<ConversationManager.Message> history) {
        if (history == null || history.isEmpty()) {
            return new ArrayDeque<>();
        }
        int maxMessages = configManager.getAgentIntentHistoryCount() * 2;
        Deque<ConversationManager.Message> recent = new ArrayDeque<>(history);
        while (recent.size() > maxMessages) {
            recent.pollFirst();
        }
        return recent;
    }

    /**
     * 解析 LLM 响应为 TaskPlan（统一输出格式，不再区分单意图/多步骤）。
     */
    private TaskPlan parseIntentFromResponse(String response) {
        if (LLMResponseUtil.isErrorResponse(response)) {
            PluginLoggerUtil.debug("意图识别", "Phase 2 收到 Provider 错误响应: {}", LogSnippetUtil.truncateForLog(response, 150));
            return TaskPlan.createInvalid(I18nService.tr("模型调用失败"), true, null);
        }
        try {
            String jsonStr = extractJson(response);
            if (jsonStr == null) {
                return TaskPlan.createInvalid(I18nService.tr("无法解析响应为 JSON"), true, null);
            }

            JsonObject json;
            try {
                json = gson.fromJson(jsonStr, JsonObject.class);
            } catch (Exception parseError) {
                String repaired = JsonSafeGetUtil.repairJsonBraces(jsonStr);
                if (!repaired.equals(jsonStr)) {
                    try {
                        json = gson.fromJson(repaired, JsonObject.class);
                        PluginLoggerUtil.debug("意图识别", "JSON 自动修复成功");
                    } catch (Exception ignored) {
                        throw parseError;
                    }
                } else {
                    throw parseError;
                }
            }

            // 统一解析为 TaskPlan（1 步或多步）
            if (json.has("goal") && json.has("steps")) {
                int rawStepCount = json.getAsJsonArray("steps").size();
                TaskPlan plan = parseTaskPlanFromResponse(json);
                if (plan != null && plan.getStepCount() > 0) {
                    return plan;
                }
                // steps 解析为空：原始有步骤但 skill_name 全无效 → 技能失败；原始无步骤 → 闲聊无效
                boolean skillFailed = rawStepCount > 0;
                return TaskPlan.createInvalid(skillFailed ? I18nService.tr("技能名称无效") : I18nService.tr("非技能请求"), skillFailed, plan != null ? plan.getReasoning() : readReasoning(json));
            }

            PluginLoggerUtil.warn("意图识别", "响应非 TaskPlan 格式: {}", LogSnippetUtil.truncateForLog(response, 150));
            return TaskPlan.createInvalid(I18nService.tr("无法解析响应为任务计划"), true, readReasoning(json));
        } catch (JsonSyntaxException | JsonIOException e) {
            PluginLoggerUtil.warn("意图识别", "意图识别 JSON 解析失败：{}。原始响应: {}", e.getMessage(), LogSnippetUtil.truncateForLog(response, 150));
            return TaskPlan.createInvalid(I18nService.tr("解析失败：{}", e.getMessage()), true, null);
        } catch (RuntimeException e) {
            PluginLoggerUtil.error("意图识别", "意图识别意外异常", e);
            return TaskPlan.createInvalid(I18nService.tr("解析失败：{}", e.getMessage()), true, null);
        }
    }

    /**
     * 校验 skill_name 是否为已注册的合法名称（精确匹配）
     */
    private boolean isValidSkillName(String skillName) {
        if (skillName == null) return false;
        return skillManager.getSkill(skillName) != null;
    }

    /**
     * 读取 LLM reasoning 字段（识别理由原文）。reasoning 可能说明任务部分因无对应能力而未达成，
     * 由 {@code AnalysisSummary} 注入二次分析提示词，供二次分析如实转达能力缺口。
     */
    private String readReasoning(JsonObject json) {
        if (json.has("reasoning") && !json.get("reasoning").isJsonNull()) {
            return json.get("reasoning").getAsString();
        }
        return null;
    }

    /**
     * 解析多步骤任务计划
     */
    private TaskPlan parseTaskPlanFromResponse(JsonObject json) {
        try {
            // LLM 判定无效意图时可能输出 goal:null（显式 JsonNull）——与 goal 缺失同语义：
            // 显式返回 null 走调用方的闲聊无效回退（普通 AI），不经 JsonNull 异常 + ERROR 日志
            if (!json.has("goal") || json.get("goal").isJsonNull()) {
                return null;
            }
            String goal = json.get("goal").getAsString();
            TaskPlan plan = new TaskPlan(goal, readReasoning(json));

            if (json.has("steps") && json.get("steps").isJsonArray()) {
                var stepsArray = json.getAsJsonArray("steps");
                for (var stepElement : stepsArray) {
                    JsonObject stepObj = stepElement.getAsJsonObject();

                    String id = stepObj.has("id") ? stepObj.get("id").getAsString() : "step_" + plan.getStepCount();

                    String skillName = null;
                    if (stepObj.has("skill_name") && !stepObj.get("skill_name").isJsonNull()) {
                        skillName = stepObj.get("skill_name").getAsString();
                    }

                    String action = null;
                    if (stepObj.has("action") && !stepObj.get("action").isJsonNull()) {
                        action = stepObj.get("action").getAsString();
                    }

                    // 解析实体（支持嵌套 JSON 对象/数组，自动序列化为字符串）
                    Map<String, String> entities = new HashMap<>();
                    if (stepObj.has("entities") && stepObj.get("entities").isJsonObject()) {
                        JsonObject entitiesObj = stepObj.getAsJsonObject("entities");
                        for (String key : entitiesObj.keySet()) {
                            var value = entitiesObj.get(key);
                            if (!value.isJsonNull()) {
                                entities.put(key, valueToString(value));
                            }
                        }
                    }

                    List<String> dependsOn = new ArrayList<>();
                    if (stepObj.has("depends_on") && stepObj.get("depends_on").isJsonArray()) {
                        var dependsArray = stepObj.getAsJsonArray("depends_on");
                        for (var depElement : dependsArray) {
                            dependsOn.add(depElement.getAsString());
                        }
                    }

                    if (skillName != null && action != null) {
                        if (!isValidSkillName(skillName)) {
                            // 多步骤任务中某个步骤的技能名无效，跳过该步骤
                            PluginLoggerUtil.debug("意图识别", "多步骤任务中跳过无效技能名称: {}", skillName);
                            continue;
                        }
                        plan.addStep(new TaskStep(id, skillName, action, entities, dependsOn));
                    }
                }
            }
            return plan;

        } catch (RuntimeException e) {
            PluginLoggerUtil.error("意图识别", "解析任务计划失败", e);
            return null;
        }
    }

    /**
     * 从响应中提取 JSON
     */
    private String extractJson(String response) {
        if (response == null) return null;

        int start = response.indexOf('{');
        int end = response.lastIndexOf('}');

        if (start != -1 && end != -1 && end > start) {
            return response.substring(start, end + 1);
        }

        return response.trim();
    }


    /**
     * 从 JSON 提取 entities（支持嵌套 JSON 对象/数组，自动序列化为字符串）。
     * 供待确认续体分类的 respond 分支提取玩家本轮新给/改的字段。
     */
    private Map<String, String> extractEntities(JsonObject json) {
        Map<String, String> entities = new HashMap<>();
        if (json.has("entities") && json.get("entities").isJsonObject()) {
            JsonObject entitiesObj = json.getAsJsonObject("entities");
            for (String key : entitiesObj.keySet()) {
                var value = entitiesObj.get(key);
                if (!value.isJsonNull()) {
                    entities.put(key, valueToString(value));
                }
            }
        }
        return entities;
    }

    /**
     * 将 JsonElement 转换为字符串
     * 简单值直接返回字符串，嵌套对象/数组序列化为 JSON 字符串
     */
    private String valueToString(com.google.gson.JsonElement value) {
        if (value.isJsonPrimitive()) {
            return value.getAsString();
        }
        // JsonObject 或 JsonArray，序列化为 JSON 字符串
        return gson.toJson(value);
    }
}

