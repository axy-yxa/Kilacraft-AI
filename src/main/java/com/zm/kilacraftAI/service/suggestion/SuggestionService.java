package com.zm.kilacraftAI.service.suggestion;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.enums.CacheCallTypeEnum;
import com.zm.kilacraftAI.common.enums.ConversationSourceEnum;
import com.zm.kilacraftAI.common.enums.OutputScenarioEnum;
import com.zm.kilacraftAI.common.util.LLMResponseUtil;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.common.util.SilentCallHandlerFactory;
import com.zm.kilacraftAI.config.SuggestionConfigManager;
import com.zm.kilacraftAI.handler.AIResponseHandler;
import com.zm.kilacraftAI.i18n.I18nService;
import com.zm.kilacraftAI.llm.LLMProvider;
import com.zm.kilacraftAI.service.conversation.ConversationManager;
import com.zm.kilacraftAI.skills.framework.task.LLMBudgetManager;
import org.bukkit.entity.Player;

import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 推荐编排服务
 *
 * <p>仅命令模式（{@link ConversationSourceEnum#COMMAND}）触发推荐；连续对话模式（CHAT）
 * 核心体验是「像聊天一样自然」，每轮蹦推荐框会打断沉浸感。调用方须在
 * {@code saveToHistory} 之后调用本方法——此时 history 末尾已含本轮 user/assistant，
 * 推荐所需的「玩家问 + AI 答」完全由 history 提供，user_prompt 无需重复注入。</p>
 *
 * <p>去重不维护额外状态，依赖对话历史 + system_prompt 双层覆盖。</p>
 *
 * @author Zm_Mmm
 * @since 2026-07-27
 */
public class SuggestionService {

    private final KilacraftAI plugin;
    private final SuggestionConfigManager config;
    private final SuggestionPromptBuilder promptBuilder;
    private final SuggestionDisplayer displayer;

    public SuggestionService(KilacraftAI plugin) {
        this.plugin = plugin;
        this.config = plugin.getSuggestionConfigManager();
        this.promptBuilder = new SuggestionPromptBuilder(plugin, config);
        this.displayer = new SuggestionDisplayer(plugin);
    }

    /**
     * 在 AI 主回复发送完毕后调用，异步生成并展示推荐问题。
     *
     * @param player     目标玩家
     * @param history    对话历史队列（已含本轮，将被截断到最近 N 轮）
     * @param playerName 玩家名
     * @param scenario   当前输出场景
     * @param source     本次对话来源（CHAT 直接 return）
     */
    public void generateAsync(Player player, Deque<ConversationManager.Message> history, String playerName, OutputScenarioEnum scenario, ConversationSourceEnum source, long sessionId) {

        // 门控：全局开关、连续对话模式不触发、场景过滤、玩家级 opt-out
        // 每个门控加 debug：玩家问"为什么没推荐"时可从日志定位是哪个门控挡的
        if (!config.isEnabled()) {
            PluginLoggerUtil.debug("对话推荐", I18nService.tr("推荐跳过：全局开关关闭（玩家 {}）", playerName));
            return;
        }
        if (source == ConversationSourceEnum.CHAT) {
            PluginLoggerUtil.debug("对话推荐", I18nService.tr("推荐跳过：连续对话模式（玩家 {}）", playerName));
            return;
        }
        if (!config.isScenarioEnabled(scenario)) {
            PluginLoggerUtil.debug("对话推荐", I18nService.tr("推荐跳过：场景未启用（玩家 {}，场景 {}）", playerName, scenario));
            return;
        }
        if (!plugin.getSuggestionManager().isSuggestionEnabled(player.getUniqueId())) {
            PluginLoggerUtil.debug("对话推荐", I18nService.tr("推荐跳过：玩家已关闭推荐（玩家 {}）", playerName));
            return;
        }

        // 预算预检：PASSIVE 档在熔断窗口内静默跳过
        LLMBudgetManager budget = plugin.getLlmOutputCoordinator() != null ? plugin.getLlmOutputCoordinator().getBudgetManager() : null;
        if (budget != null && !budget.tryAcquire(player.getUniqueId(), LLMBudgetManager.Priority.PASSIVE)) {
            PluginLoggerUtil.debug("对话推荐", I18nService.tr("LLM 预算熔断中，跳过推荐（玩家 {}）", playerName));
            return;
        }

        int maxCount = config.getMaxSuggestions();

        SuggestionPromptBuilder.SuggestionPrompt prompt = promptBuilder.build(player);

        // 静默 handler（通用工厂）：响应只从 future 拿，不向玩家输出（见 SilentCallHandlerFactory）
        AIResponseHandler handler = SilentCallHandlerFactory.silent(player.getUniqueId(), sessionId, playerName, "对话推荐");

        // 截断 history 到最近 N 轮（复用 intent_history_count，与主对话意图识别同源）。
        // 浅拷贝快照（Message 字段不可变，浅拷贝=深拷贝语义）后再裁剪，避免影响调用方的 history。
        int maxMessages = plugin.getConfigManager().getAgentIntentHistoryCount() * 2;
        Deque<ConversationManager.Message> recentHistory = new ArrayDeque<>(history);
        while (recentHistory.size() > maxMessages) {
            recentHistory.pollFirst();
        }

        LLMProvider provider = plugin.getLlmManager().getCurrentProvider();
        provider.processRequestWithCustomSystemPrompt(prompt.userPrompt(), player, recentHistory, handler, prompt.systemPrompt(), false, true, false, CacheCallTypeEnum.SUGGESTION).orTimeout(config.getTimeoutSeconds(), TimeUnit.SECONDS).thenAccept(rawResponse -> {
            if (rawResponse == null || rawResponse.isEmpty()) {
                PluginLoggerUtil.debug("对话推荐", I18nService.tr("LLM 为 {} 返回了空的推荐话题", playerName));
                return;
            }
            List<String> suggestions = parseSuggestions(rawResponse, maxCount, playerName);
            if (suggestions.isEmpty()) {
                PluginLoggerUtil.debug("对话推荐", I18nService.tr("LLM 为 {} 返回了空的推荐话题", playerName));
                return;
            }

            PluginLoggerUtil.debug("对话推荐", I18nService.tr("展示给 {} 的前 {} 条推荐：{}", playerName, suggestions.size(), String.join(" | ", suggestions)));

            // Mod 通道分流：装了 Mod 的玩家走 RECOMMEND 包（Mod 自渲染可点击按钮），否则原生聊天框展示
            if (plugin.getModConnectionManager() != null && plugin.getModChannelHandler() != null && plugin.getModConnectionManager().isModReady(player.getUniqueId())) {
                plugin.getModChannelHandler().sendRecommend(player, sessionId, suggestions);
            } else {
                displayer.display(player, suggestions, config.getDisplayTitle(), config.getDisplayClickHint(), config.getDisplaySeparator());
            }
        }).exceptionally(ex -> {
            PluginLoggerUtil.warn("对话推荐", I18nService.tr("为 {} 生成推荐话题失败: {}", playerName, ex.getMessage()));
            return null;
        });
    }

    private List<String> parseSuggestions(String raw, int maxCount, String playerName) {
        // LLM 错误响应以 §c 开头（错误信号协议），不当推荐
        if (LLMResponseUtil.isErrorResponse(raw)) {
            return Collections.emptyList();
        }
        List<String> candidates = extractVerdictThenSuggestions(raw);
        // AI 原始输出全量（保持 LLM 产出的价值顺序），与展示日志对照可看出截断与遗漏
        if (!candidates.isEmpty()) {
            PluginLoggerUtil.debug("对话推荐", I18nService.tr("AI 原始推荐（玩家 {}，价值从高到低，共 {} 条）：{}", playerName, candidates.size(), String.join(" | ", candidates)));
        }
        return candidates.stream().limit(maxCount).collect(Collectors.toList());
    }

    /**
     * 解析「先判断、再推荐」格式的输出。
     *
     * <p>约定：第一行是判断——有无可往下走的话题；判断为「有」时，其后每行一条推荐。第一行永远不当推荐，
     * 无论模型有没有按约定带上 NONE。这样闲聊、反复问同一件事这类场景在判断阶段就被挡下，不会进入推荐。</p>
     *
     * <p>兼容旧格式：服主自定义的提示词若没有「先判断」这一步，第一行就是推荐本身。只有当第一行确实是
     * 判断句时才按新格式解析；否则整段都当推荐，与此前的行为一致。</p>
     *
     * @return 推荐列表；判断为「没有」时为空
     */
    static List<String> extractVerdictThenSuggestions(String raw) {
        if (raw == null) {
            return Collections.emptyList();
        }
        String[] lines = raw.split("\\r?\\n");
        if (lines.length == 0) {
            return Collections.emptyList();
        }
        String first = lines[0].trim();
        boolean isVerdictLine = NO_TOPIC_VERDICT.matcher(first).find() || HAS_TOPIC_VERDICT.matcher(first).find();
        if (!isVerdictLine) {
            // 旧格式：没有判断行，整段都是推荐
            return toSuggestions(lines, 0);
        }
        // 判断为「没有」（或 NONE）：不推荐。只认显式的「有」——拿不准、答非所问的一律视为没有
        if (!HAS_TOPIC_VERDICT.matcher(first).find()) {
            return Collections.emptyList();
        }
        return toSuggestions(lines, 1);
    }

    private static List<String> toSuggestions(String[] lines, int from) {
        List<String> out = new ArrayList<>();
        for (int i = from; i < lines.length; i++) {
            String s = stripListPrefix(lines[i].trim());
            if (!s.isEmpty()) {
                out.add(s);
            }
        }
        return out;
    }

    /**
     * 判断句的识别。中英都认，允许「第一步：」之类的前缀。
     *
     * <p>「有」「没有」之后必须紧跟标点、空白或行尾（「有：理由」「没有。」「Yes — …」「No」），
     * 不能直接接名词——否则一条以「有」开头的推荐（「有人在线吗」）会被误当成判断句吞掉。</p>
     */
    private static final String VERDICT_PREFIX = "(?:第[一二]步\\s*[:：]?\\s*|(?:Step|VERDICT|判断)\\s*\\d*\\s*[:：]?\\s*)?";
    private static final String AFTER_VERDICT_WORD = "(?=$|[\\s：:。，,、．.—\\-–()（)])";
    private static final Pattern HAS_TOPIC_VERDICT = Pattern.compile(
            "^" + VERDICT_PREFIX + "(?:(?!没有)有" + AFTER_VERDICT_WORD + "|Yes\\b)", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern NO_TOPIC_VERDICT = Pattern.compile(
            "^" + VERDICT_PREFIX + "(?:没有" + AFTER_VERDICT_WORD + "|No\\b|NONE\\b)", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /**
     * 去除推荐项开头的列表前缀（编号、序号、项目符号）。
     */
    private static final Pattern LIST_PREFIX = Pattern.compile("^(?:(?:[（(\\[]\\d+[)）\\]]|\\d+[)）、,.](?!\\d)|[\\u2460-\\u2473]|[一二三五六七八九十]+、)\\s*|[\\-\\*•·◦▪●○■□]\\s+)+");

    static String stripListPrefix(String s) {
        String prev;
        String cur = s;
        do {
            prev = cur;
            cur = LIST_PREFIX.matcher(prev).replaceFirst("");
        } while (!cur.equals(prev));
        return cur;
    }
}
