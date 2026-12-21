package com.zm.kilacraftAI.llm;

import com.google.gson.*;
import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.enums.CacheCallTypeEnum;
import com.zm.kilacraftAI.common.enums.MessageRoleEnum;
import com.zm.kilacraftAI.common.exception.EmptyResponseException;
import com.zm.kilacraftAI.common.exception.LLMException;
import com.zm.kilacraftAI.common.util.LLMResponseUtil;
import com.zm.kilacraftAI.common.util.LogSnippetUtil;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.compat.folia.FoliaCompat;
import com.zm.kilacraftAI.config.ConfigManager;
import com.zm.kilacraftAI.handler.AIResponseHandler;
import com.zm.kilacraftAI.i18n.I18nService;
import com.zm.kilacraftAI.i18n.LanguageRegistry;
import com.zm.kilacraftAI.i18n.TextProcessorFactory;
import com.zm.kilacraftAI.llm.cache.CacheMetricsCollector;
import com.zm.kilacraftAI.llm.cache.CacheMetricsParser;
import com.zm.kilacraftAI.llm.cache.CacheMetricsResult;
import com.zm.kilacraftAI.llm.cache.SSEParseResult;
import com.zm.kilacraftAI.service.conversation.ConversationManager;
import com.zm.kilacraftAI.service.conversation.SessionKey;
import com.zm.kilacraftAI.service.player.PlayerMetaCollector;
import com.zm.kilacraftAI.service.profile.ProfileManager;
import com.zm.kilacraftAI.skills.framework.lifecycle.LifecycleHookRegistry;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.LlmCallEvents.LlmCallEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.event.LlmCallEvents.ReasoningEvent;
import okhttp3.*;
import okhttp3.internal.http2.ConnectionShutdownException;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.io.BufferedReader;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * 通用 LLM 提供商
 * <p>
 * 支持所有遵循 OpenAI 标准 API 格式的 LLM 厂商（DeepSeek、智谱AI、Moonshot 等）
 * 配置驱动，无需为每个厂商单独编写适配器
 *
 * @author Zm_Mmm
 * @since 2026-04-03
 */
public class GenericLLMProvider implements LLMProvider, ThinkingModelCapable {

    private static final int LOG_TRUNCATE_LENGTH = 50;
    /**
     * 原生联网搜索能力探测的超时：探测只借服务端的参数校验出结论，正常几百毫秒内返回
     */
    private static final int PROBE_TIMEOUT_SECONDS = 10;
    /**
     * 带服务端工具且开启思考时的输出长度下限：深度搜索的推理有几百 token，
     * 与配置的默认上限同量级，不抬高的话正文会被思考挤掉
     */
    static final int NATIVE_SEARCH_THINKING_MIN_TOKENS = 2000;

    // 性能优化：预分配缓冲区容量
    private static final int BUFFER_SIZE = 8192;
    private static final int INITIAL_RESPONSE_CAPACITY = 512;
    private static final int INITIAL_STREAM_CAPACITY = 256;

    private final KilacraftAI plugin = KilacraftAI.getInstance();
    private final ConfigManager configManager;
    private final OkHttpClient httpClient;
    private final Gson gson;

    /**
     * 获取共享的 HTTP 客户端（实现 ThinkingModelCapable 接口）
     */
    @Override
    public OkHttpClient getSharedHttpClient() {
        return httpClient;
    }

    private volatile String cachedApiKey;
    private volatile String cachedApiUrl;
    private volatile String cachedModel;
    private volatile Double cachedTemperature;
    private volatile Integer cachedMaxTokens;
    private volatile Boolean cachedDebugMode;
    private volatile Boolean cachedKnowledgeEnabled;

    /**
     * 原生联网搜索的能力状态，按「接口地址 + 模型」记忆；重载切换配置后再切回来不用重探
     */
    private final DeepSeekServerTools serverTools;

    /**
     * 在途请求注册表：玩家 UUID → 该玩家所有在途 OkHttp Call。玩家下线时取消未完成调用，避免 token/IO 线程浪费与离线后错乱回调。
     */
    private final Map<SessionKey, Set<Call>> inFlightCalls = new ConcurrentHashMap<>();

    /**
     * 静默取消标记——玩家主动 STOP_GENERATION 时设，SSE catch 检测到则不发 handleError
     * （玩家已知停止，不需要错误提示）。与下线取消（非静默，但离线 sendError 自然无害）区分。
     */
    private final Set<SessionKey> silentCancelRequested = ConcurrentHashMap.newKeySet();

    /**
     * per-player 最近一次 LLM 调用的 totalTokens（prompt+completion）。
     * 供 Mod 端 STREAM_END 的 token 标注读取。per-player 在途互斥保证无并发覆盖。
     * -1 表示该玩家无可用数据（请求失败/无 usage/未发起过请求）。
     */
    private final Map<SessionKey, Integer> lastTotalTokens = new ConcurrentHashMap<>();

    /**
     * 注册在途 Call（请求发出前调用）。playerId 为 null 时（无玩家上下文）不注册。
     */
    private void registerInFlight(UUID playerId, long sessionId, Call call) {
        if (playerId == null || call == null) return;
        inFlightCalls.computeIfAbsent(new SessionKey(playerId, sessionId), k -> Collections.newSetFromMap(new ConcurrentHashMap<>())).add(call);
    }

    /**
     * 注销在途 Call（请求结束后调用）。
     */
    private void unregisterInFlight(UUID playerId, long sessionId, Call call) {
        if (playerId == null || call == null) return;
        inFlightCalls.computeIfPresent(new SessionKey(playerId, sessionId), (k, calls) -> {
            calls.remove(call);
            return calls.isEmpty() ? null : calls;
        });
    }

    /**
     * 取消指定玩家所有在途 LLM 调用。玩家下线时由 ChatListener 调用，中断已发出的 HTTP 请求。
     *
     * @param playerId 玩家 UUID
     */
    @Override
    public void cancelInFlight(UUID playerId) {
        if (playerId == null) return;
        // 玩家下线时一并清理该玩家全部会话键的 token 缓存（避免 Map 无界增长）
        lastTotalTokens.keySet().removeIf(k -> k.playerId().equals(playerId));
        cancelInFlightAndGetCount(playerId);
    }

    /**
     * 取消指定会话的在途调用（会话级原语——内环超时自救等单会话粒度场景）。
     * 与 {@link #cancelInFlightSilent} 的区别：不设静默标记，取消引发的失败按正常错误路径传播。
     */
    @Override
    public void cancelInFlight(UUID playerId, long sessionId) {
        if (playerId == null) return;
        cancelKeyAndGetCount(new SessionKey(playerId, sessionId));
    }

    /**
     * 取消在途调用并返回实际取消的 Call 数（供 cancelInFlightSilent 判断是否需要设静默标记）。
     */
    private int cancelInFlightAndGetCount(UUID playerId) {
        if (playerId == null) return 0;
        int count = 0;
        // 玩家级取消：遍历该玩家全部会话键（跨会话并发时逐键取消）
        for (SessionKey key : inFlightCalls.keySet().toArray(new SessionKey[0])) {
            if (key.playerId().equals(playerId)) {
                count += cancelKeyAndGetCount(key);
            }
        }
        return count;
    }

    /**
     * 取消指定会话键的在途 Call 并返回实际取消数。
     */
    private int cancelKeyAndGetCount(SessionKey key) {
        Set<Call> calls = inFlightCalls.remove(key);
        if (calls == null) return 0;
        int count = 0;
        for (Call call : calls) {
            if (!call.isCanceled()) {
                try {
                    call.cancel();
                    count++;
                } catch (Exception ignored) {
                    // 取消失败忽略，连接池回收时自然清理
                }
            }
        }
        if (count > 0) {
            PluginLoggerUtil.debug("LLM请求", "已取消 {} 的 {} 个在途 LLM 调用", key, count);
        }
        return count;
    }

    /**
     * 静默取消（玩家主动 STOP_GENERATION 用）——仅当确实有在途 Call 被取消时才设静默标记，
     * SSE catch 检测到标记则不发 handleError（玩家已知停止，不弹错误提示）。
     * 若请求已自然完成（无在途 Call），不设标记，避免残留标记误静默后续无关错误。
     */
    public void cancelInFlightSilent(UUID playerId, long sessionId) {
        if (playerId == null) return;
        // 先设标记再 cancel：cancel 触发的 IOException 在 SSE catch 检测标记，
        // 若 cancel 未实际取消任何 Call（请求已完成），立即 remove 标记避免残留。
        SessionKey key = new SessionKey(playerId, sessionId);
        silentCancelRequested.add(key);
        int cancelled = cancelKeyAndGetCount(key);
        if (cancelled == 0) {
            silentCancelRequested.remove(key);
        }
    }

    /**
     * 缓存最近一次 LLM 调用的 totalTokens，供 Mod 端 STREAM_END 的 token 标注读取。
     */
    private void cacheTotalTokens(UUID playerId, long sessionId, JsonObject usage) {
        if (playerId == null) return;
        int total = extractTotalTokens(usage);
        if (total > 0) {
            lastTotalTokens.put(new SessionKey(playerId, sessionId), total);
        }
    }

    /**
     * 提取 usage 的总 token 数：优先 total_tokens，缺失时回退 prompt+completion 求和
     * （部分中转平台不返回 total_tokens），均无返回 0。
     */
    private static int extractTotalTokens(JsonObject usage) {
        if (usage == null) return 0;
        if (usage.has("total_tokens") && !usage.get("total_tokens").isJsonNull()) {
            return usage.get("total_tokens").getAsInt();
        }
        if (usage.has("prompt_tokens") && !usage.get("prompt_tokens").isJsonNull() && usage.has("completion_tokens") && !usage.get("completion_tokens").isJsonNull()) {
            return usage.get("prompt_tokens").getAsInt() + usage.get("completion_tokens").getAsInt();
        }
        return 0;
    }

    /**
     * 读取玩家最近一次 LLM 调用的 totalTokens（-1 表示无数据）。
     * 读取后清除（一次性消费，避免下次请求读到旧值）。
     */
    public int consumeLastTotalTokens(UUID playerId, long sessionId) {
        if (playerId == null) return -1;
        Integer tokens = lastTotalTokens.remove(new SessionKey(playerId, sessionId));
        return tokens != null ? tokens : -1;
    }

    public GenericLLMProvider() {
        this(new DeepSeekServerTools());
    }

    GenericLLMProvider(DeepSeekServerTools serverTools) {
        this.configManager = plugin.getConfigManager();
        this.serverTools = serverTools;

        // 连接池与 IO_POOL 配合：同步 execute() 每个线程需要一个连接
        // 连接数 = IO_POOL 最大线程数 = min(CPU*4, 128)
        // keepAlive 5分钟：LLM 请求间隔通常较短，复用连接减少 TCP 握手开销
        int ioPoolMaxThreads = Math.min(Runtime.getRuntime().availableProcessors() * 4, 128);
        ConnectionPool connectionPool = new ConnectionPool(ioPoolMaxThreads, 5, TimeUnit.MINUTES);
        this.httpClient = new OkHttpClient.Builder().connectionPool(connectionPool).connectTimeout(30, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).writeTimeout(30, TimeUnit.SECONDS).retryOnConnectionFailure(true).build();
        this.gson = new Gson();

        refreshConfigCache();

        PluginLoggerUtil.info("I/O线程池", "初始化HTTP连接池");
    }

    @Override
    public void refreshConfigCache() {
        this.cachedApiKey = configManager.getLlmApiKey();
        this.cachedApiUrl = configManager.getLlmApiUrl();
        this.cachedModel = configManager.getLlmModel();
        this.cachedTemperature = configManager.getTemperature();
        this.cachedMaxTokens = configManager.getMaxTokens();
        this.cachedDebugMode = configManager.isDebugMode();
        this.cachedKnowledgeEnabled = configManager.isKnowledgeEnabled();

        // 原生联网搜索：启动与重载时探测一次，已有结论的「接口地址 + 模型」不会重发
        probeNativeSearch(true);
    }

    /**
     * 构建 HTTP 请求（优化：复用 Request.Builder）
     */
    private Request buildRequest(JsonObject requestBody) {
        return jsonPost(cachedApiUrl, cachedApiKey, requestBody);
    }

    /**
     * 构建发往 OpenAI 兼容端点的 JSON POST 请求。
     *
     * <p>不要手工设置 {@code Accept-Encoding}：OkHttp 只在自己协商压缩时才透明解压，
     * 手工设置会让端点返回的 gzip 流被当成文本读。</p>
     */
    private static Request jsonPost(String apiUrl, String apiKey, JsonObject requestBody) {
        return new Request.Builder().url(apiUrl).addHeader("Authorization", "Bearer " + apiKey).addHeader("Content-Type", "application/json").post(RequestBody.create(requestBody.toString(), MediaType.parse("application/json"))).build();
    }

    /**
     * 原生联网搜索的能力探测。启动、重载时无视重试间隔（明确要「再试一次」的场合）；
     * 请求路径上只在间隔之外补探，避免端点异常时每次对话都去撞一遍
     *
     * @param bypassBackoff 是否无视重试间隔
     */
    private CompletableFuture<DeepSeekServerTools.Outcome> probeNativeSearch(boolean bypassBackoff) {
        String apiUrl = cachedApiUrl;
        String apiKey = cachedApiKey;
        String model = cachedModel;
        // 没有可用的地址或密钥时无从探测，保持未知
        if (!DeepSeekServerTools.isCandidate(model) || apiUrl == null || apiUrl.isBlank() || apiKey == null || apiKey.isBlank()) {
            return CompletableFuture.completedFuture(new DeepSeekServerTools.Outcome(serverTools.stateOf(apiUrl, model), null, null));
        }
        CompletableFuture<DeepSeekServerTools.Outcome> outcome = serverTools.probeAsync(FoliaCompat.getIOPool(), this::sendProbe, apiUrl, apiKey, model, bypassBackoff);
        outcome.thenAccept(o -> logNativeSearchProbe(o, model));
        return outcome;
    }

    /**
     * 原生联网搜索的状态与对应模型，供 /kila doctor 展示
     */
    public NativeSearchStatus nativeSearchStatus() {
        return new NativeSearchStatus(serverTools.stateOf(cachedApiUrl, cachedModel), cachedModel);
    }

    /**
     * 立即重探一次原生联网搜索（无视重试间隔），返回这次探测的结局；
     * 已有结论时直接带回，探测在途时等在途那一次
     */
    public CompletableFuture<DeepSeekServerTools.Outcome> reprobeNativeSearch() {
        return probeNativeSearch(true);
    }

    /**
     * 原生联网搜索的状态快照
     *
     * @param state 当前状态
     * @param model 对话模型名
     */
    public record NativeSearchStatus(DeepSeekServerTools.State state, String model) {
    }

    /**
     * 发出探测请求：声明工具但用 {@code tool_choice: none} 整体关闭，只借服务端的参数校验得出结论
     *
     * @return HTTP 状态码
     */
    private int sendProbe(String apiUrl, String apiKey, String model) throws IOException {
        okhttp3.Call call = httpClient.newCall(jsonPost(apiUrl, apiKey, DeepSeekServerTools.probeBody(model)));
        call.timeout().timeout(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        try (Response response = call.execute()) {
            int status = response.code();
            if (status == 400 || status == 422) {
                PluginLoggerUtil.debug("LLM请求", "原生联网搜索探测被拒绝（HTTP {}）：{}", status, readSnippet(response));
            }
            return status;
        }
    }

    private static String readSnippet(Response response) {
        try {
            return response.body() != null ? LogSnippetUtil.truncateForLog(response.body().string(), 300) : "";
        } catch (IOException e) {
            return "";
        }
    }

    private void logNativeSearchProbe(DeepSeekServerTools.Outcome outcome, String model) {
        if (!outcome.attempted()) {
            return;
        }
        switch (outcome.state()) {
            case SUPPORTED -> PluginLoggerUtil.info("LLM请求", "原生联网搜索已启用（模型：{}）", model);
            case UNSUPPORTED -> PluginLoggerUtil.info("LLM请求", "当前端点或模型不支持原生联网搜索，已自动关闭");
            default -> {
                if (outcome.httpStatus() != null) {
                    PluginLoggerUtil.warn("LLM请求", "原生联网搜索探测失败（HTTP {}），稍后重试", outcome.httpStatus());
                } else {
                    PluginLoggerUtil.warn("LLM请求", I18nService.tr("原生联网搜索探测请求异常，稍后重试"), outcome.exception());
                }
            }
        }
    }

    /**
     * 当前配置的原生联网搜索状态；状态未知时顺带在后台补探一次（本次请求不带工具）
     */
    private DeepSeekServerTools.State nativeSearchState() {
        DeepSeekServerTools.State state = serverTools.stateOf(cachedApiUrl, cachedModel);
        if (state == DeepSeekServerTools.State.UNKNOWN) {
            probeNativeSearch(false);
        }
        return state;
    }

    /**
     * 端点是否以「工具不可用」拒绝了本次请求。只认 400 / 422 且错误体提到工具，
     * 内容风控、参数错误之类的 400 照旧走分类化的错误提示
     */
    static boolean isServerToolRejected(int code, String errorBody) {
        return (code == 400 || code == 422) && errorBody != null && errorBody.toLowerCase(Locale.ROOT).contains("tool");
    }

    /**
     * 提取搜索查询关键词
     *
     * @param userMessage 完整的提示词（包含历史、当前输入、执行结果）
     * @return 优化后的搜索查询（空格分隔的关键词）
     */
    private String extractSearchQuery(String userMessage) {
        if (userMessage == null || userMessage.isEmpty()) {
            return userMessage;
        }

        String contentForExtraction = userMessage;

        // 意图识别场景：提取用户原始输入
        // 标记可能被翻译（"用户说：" / "User says: "）
        String userSaysMarker = I18nService.tr("用户说：");
        int userInputIndex = contentForExtraction.indexOf(userSaysMarker);
        if (userInputIndex < 0) {
            // 回退：尝试中文原始标记（兼容未翻译场景）
            userInputIndex = contentForExtraction.indexOf("用户说：");
        }
        if (userInputIndex >= 0) {
            String afterMarker = contentForExtraction.substring(userInputIndex + userSaysMarker.length());

            // 查找结束位置：空行或指令词
            int endPosition = afterMarker.length();

            int doubleNewline = afterMarker.indexOf("\n\n");
            if (doubleNewline >= 0) {
                endPosition = doubleNewline;
            }

            // 查找指令词（可能被翻译）
            String pleaseAnalyze = I18nService.tr("请分析");
            int pleaseAnalyzeIdx = afterMarker.indexOf(pleaseAnalyze);
            if (pleaseAnalyzeIdx >= 0 && pleaseAnalyzeIdx < endPosition) {
                endPosition = pleaseAnalyzeIdx;
            }
            // 回退：尝试中文原始
            if (!"请分析".equals(pleaseAnalyze)) {
                int fallback = afterMarker.indexOf("请分析");
                if (fallback >= 0 && fallback < endPosition) {
                    endPosition = fallback;
                }
            }

            contentForExtraction = afterMarker.substring(0, endPosition).trim();

            PluginLoggerUtil.debug("知识库", "提取的内容: {}", contentForExtraction);
            return toSearchQuery(contentForExtraction);
        }

        contentForExtraction = extractCleanContent(contentForExtraction);

        PluginLoggerUtil.debug("知识库", "提取的内容: {}", contentForExtraction);
        return toSearchQuery(contentForExtraction);
    }

    /**
     * 根据当前语言选择关键词提取策略
     */
    private String toSearchQuery(String content) {
        int keywordTopK = configManager.getKeywordTopK();
        return TextProcessorFactory.get().toSearchQuery(content, keywordTopK);
    }

    /**
     * 从统一格式的摘要中提取玩家原始输入用于关键词提取。
     *
     * <p>知识库检索查询词只应来自玩家原始输入——[识别说明]（意图识别 reasoning 注入）、
     * [执行结果]（技能执行产物，message 形态不可控且含坐标/数量等动态数据）均为噪音：
     * 玩家原始意图已覆盖检索意图（核心概念都在输入里），执行结果增量对静态知识库检索
     * 无增益，且执行结果每次不同会污染检索词稳定性。</p>
     *
     * @param content 截取后的业务内容
     * @return 玩家原始输入文本（无标记注入时原样返回）
     */
    private String extractCleanContent(String content) {
        // 二次分析/摘要格式：[用户输入] 段即玩家原始输入，提取到下一个标记为止
        // （[识别说明]/[任务目标]/[执行结果]/[统计]，findNextMarker 已包含全部标记）
        String userInputMarker = I18nService.tr("[用户输入]");
        int userInputStart = content.indexOf(userInputMarker);
        if (userInputStart < 0) {
            userInputStart = content.indexOf("[用户输入]"); // 回退中文原始
        }
        if (userInputStart >= 0) {
            int textStart = userInputStart + userInputMarker.length();
            int textEnd = findNextMarker(content, textStart);
            return content.substring(textStart, textEnd).trim();
        }

        // 普通 AI 注入路径（无 [用户输入] 标记）：玩家消息后的 [识别说明]/[系统提示： 注入为噪音，截断
        int noiseIndex = content.length();
        for (String marker : new String[]{I18nService.tr("[识别说明]"), "[识别说明]", "[系统提示："}) {
            int idx = content.indexOf(marker);
            if (idx >= 0 && idx < noiseIndex) {
                noiseIndex = idx;
            }
        }
        return content.substring(0, noiseIndex).trim();
    }

    /**
     * 查找下一个格式标记的位置
     */
    private int findNextMarker(String content, int fromIndex) {
        // 同时查找翻译后和中文原始的标记；[识别说明] 必须包含——它是 [用户输入] 之后注入的
        // 意图识别 reasoning，若不作为边界会被并入"用户输入"段污染知识库检索词
        String[] markers = {I18nService.tr("[识别说明]"), I18nService.tr("[任务目标]"), I18nService.tr("[执行结果]"), I18nService.tr("[统计]"), "[识别说明]", "[任务目标]", "[执行结果]", "[统计]"};
        int nearest = content.length();
        for (String marker : markers) {
            int idx = content.indexOf(marker, fromIndex);
            if (idx >= fromIndex && idx < nearest) {
                nearest = idx;
            }
        }
        return nearest;
    }

    /**
     * 打印 debug 模式下的请求详情
     */
    private void printDebugLog(String playerName, String userMessage, Deque<ConversationManager.Message> history, @Nullable CacheCallTypeEnum cacheCallTypeEnum) {
        String scenario = cacheCallTypeEnum != null ? I18nService.tr(cacheCallTypeEnum.getDisplayName()) : I18nService.tr("未分类");
        PluginLoggerUtil.debug("LLM请求", "========== API 请求开始 [场景: {}] ==========", scenario);
        PluginLoggerUtil.debug("LLM请求", "玩家：{}", playerName);
        PluginLoggerUtil.debug("LLM请求", "当前消息：{}", userMessage);

        if (history != null && !history.isEmpty()) {
            PluginLoggerUtil.debug("LLM请求", "历史对话数量：{} 条", history.size());
            int index = 0;
            for (ConversationManager.Message msg : history) {
                index++;
                String content = msg.getContent();
                if (MessageRoleEnum.ASSISTANT.value().equals(msg.getRole()) && content.length() > LOG_TRUNCATE_LENGTH) {
                    content = content.substring(0, LOG_TRUNCATE_LENGTH) + I18nService.tr("... (共{} 字符)", msg.getContent().length());
                }
                PluginLoggerUtil.debug("LLM请求", "历史 [{}] ({}): {}", index, msg.getRole(), content);
            }
        } else {
            PluginLoggerUtil.debug("LLM请求", "历史对话：无");
        }
    }

    @Override
    public CompletableFuture<String> processRequestWithCustomSystemPrompt(String userMessage, @Nullable Player player, Deque<ConversationManager.Message> history, AIResponseHandler responseHandler, String staticSystemPrompt, boolean enableKnowledgeRetrieval, boolean enableDebugLog, boolean enableJsonOutput, @Nullable CacheCallTypeEnum cacheCallTypeEnum) {
        return CompletableFuture.supplyAsync(() -> {
            // 提升到 try 外：外层 catch 需要消费 silentCancelRequested 标记（STOP cancel 落在 execute() 阶段时）
            UUID inFlightPlayerId = null;
            long inFlightSessionId = 0;
            // LLM 调用完成钩子数据（finally 里 fire——成功/失败/取消都配对）
            boolean llmSucceeded = false;
            String llmResult = null;
            String llmReasoning = null;
            int llmTokens = 0;
            try {
                // 调试日志（player 为 null 时取 handler 玩家名，如触发指令构造等无玩家上下文调用）
                if (enableDebugLog && cachedDebugMode) {
                    String logName = player != null ? player.getName() : (responseHandler != null && responseHandler.getPlayerName() != null ? responseHandler.getPlayerName() : "Unknown");
                    printDebugLog(logName, userMessage, history, cacheCallTypeEnum);
                }

                // 知识检索增强
                // 命中的知识上下文拼到 user 消息、紧贴查询之前；与动态上下文一样置于 user 端（不污染 system 前缀缓存）
                String knowledgeContext = null;
                if (enableKnowledgeRetrieval && cachedKnowledgeEnabled) {
                    var knowledgeRetriever = plugin.getKnowledgeRetriever();

                    if (knowledgeRetriever != null) {
                        String searchQuery = extractSearchQuery(userMessage);

                        var relevantKnowledge = knowledgeRetriever.retrieveKnowledge(searchQuery);

                        if (!relevantKnowledge.isEmpty()) {
                            knowledgeContext = knowledgeRetriever.formatAsContext(relevantKnowledge);
                            PluginLoggerUtil.debug("LLM请求", "已添加 {} 个知识片段到上下文中", relevantKnowledge.size());
                        }
                    }
                }

                // 构建 SSE 流式请求体（system 纯静态、动态上下文+KB+查询统一组装到 user 消息）
                BuiltRequest built = buildRequestBody(userMessage, player, history, staticSystemPrompt, knowledgeContext, enableJsonOutput, cacheCallTypeEnum, responseHandler);

                Request request = buildRequest(built.body());

                okhttp3.Call httpCall = httpClient.newCall(request);
                inFlightPlayerId = responseHandler != null ? responseHandler.getPlayerId() : null;
                inFlightSessionId = responseHandler != null ? responseHandler.getSessionId() : 0;
                registerInFlight(inFlightPlayerId, inFlightSessionId, httpCall);
                // 全局预算记账（所有 LLM 入口的唯一咽喉）：每次实际调 LLM 都记一次。
                // 预算口径：意图识别（Phase1/Phase2/重跑/续体分类）注册 inFlightCalls（可被取消）但
                // countsToBudget()=false 不计入——识别属物理隔离内部步骤；面向玩家的轮次开销
                // （裁决/转述/普通对话/问候/推荐）计入。熔断只降级 PASSIVE 输出（问候/推荐），
                // 玩家主动请求（PLAYER_ACTIVE）永不熔断。
                if (inFlightPlayerId != null && (responseHandler == null || responseHandler.countsToBudget())) {
                    var budget = plugin.getLlmOutputCoordinator();
                    if (budget != null) {
                        budget.getBudgetManager().recordCall(inFlightPlayerId);
                    }
                }
                // 生命周期钩子：LLM 调用开始
                LifecycleHookRegistry.getInstance().fireLlmCallStart(new LlmCallEvent(inFlightPlayerId, inFlightSessionId, cacheCallTypeEnum, enableJsonOutput, isThinkingEnabled(player, cacheCallTypeEnum), null, null, 0));
                try {
                    try (Response response = httpCall.execute()) {
                        if (!response.isSuccessful()) {
                            // 读取错误响应体用于降级判断。注意：response.message() 只是 HTTP reason phrase
                            // （通常是 "Bad Request"），不含厂商错误详情，无法据此判断是否因 response_format 报错。
                            String errorBody = "";
                            try {
                                if (response.body() != null) {
                                    errorBody = response.body().string();
                                }
                            } catch (IOException ignored) {
                                // 读取错误体失败不影响后续错误提示
                            }
                            // 检测是否为 response_format 不支持的错误（错误体含 response_format 字样）
                            if (enableJsonOutput && response.code() == 400 && errorBody.contains("response_format")) {
                                // 自动降级：重新调用，不启用 JSON 输出。
                                // enableJsonOutput=false 后不会再进入此分支（天然防递归）。
                                PluginLoggerUtil.warn("LLM请求", "当前 LLM 不支持 response_format，自动降级为普通模式");
                                return processRequestWithCustomSystemPrompt(userMessage, player, history, responseHandler, staticSystemPrompt, enableKnowledgeRetrieval, enableDebugLog, false, cacheCallTypeEnum).join();
                            }
                            // 端点拒绝服务端工具：记住结论，本次请求去掉工具重试。
                            // 状态已是「不支持」，重建的请求自然不带工具，不会再次进入此分支
                            if (built.nativeSearch() && isServerToolRejected(response.code(), errorBody)) {
                                PluginLoggerUtil.warn("LLM请求", "当前端点不支持原生联网搜索，本次请求已去掉工具后重试");
                                serverTools.markUnsupported(built.apiUrl(), built.model());
                                return processRequestWithCustomSystemPrompt(userMessage, player, history, responseHandler, staticSystemPrompt, enableKnowledgeRetrieval, enableDebugLog, enableJsonOutput, cacheCallTypeEnum).join();
                            }
                            // 分类化错误：游戏内只显示分类提示（如"模型名有误，请检查 llm.yml"），
                            // 厂商原始错误体进控制台 WARN。与异常分支一致地走 handleError，
                            // 让 PlayerResponseHandler 清掉"正在思考中"占位符并把错误提示给玩家。
                            String errorMsg = LLMResponseUtil.errorResponse(buildHttpErrorMessage(response.code(), errorBody));
                            if (responseHandler != null) {
                                responseHandler.handleError(errorMsg);
                            }
                            return errorMsg;
                        }

                        // 对话推荐的提示词允许模型输出空，空结果不是错误
                        boolean allowEmpty = cacheCallTypeEnum == CacheCallTypeEnum.SUGGESTION;
                        SSEParseResult parseResult = parseSSEStream(response, responseHandler, inFlightPlayerId, cacheCallTypeEnum, built.nativeSearch(), allowEmpty);
                        if (cacheCallTypeEnum != null) {
                            recordCacheMetrics(cacheCallTypeEnum, parseResult);
                        }
                        // 生命周期钩子：LLM 调用完成（success 标志——异常/取消路径在 finally 也 fire，
                        // 保证 begin/complete 配对，消费者可据此清 reasoning 状态）
                        llmSucceeded = true;
                        llmResult = parseResult.content();
                        llmReasoning = parseResult.reasoning();
                        llmTokens = extractTotalTokens(parseResult.usage());
                        return parseResult.content();
                    }
                } finally {
                    unregisterInFlight(inFlightPlayerId, inFlightSessionId, httpCall);
                    // 生命周期钩子：LLM 调用完成（无论成功/失败/取消都 fire——begin/complete 严格配对）
                    LifecycleHookRegistry.getInstance().fireLlmCallComplete(new LlmCallEvent(inFlightPlayerId, inFlightSessionId, cacheCallTypeEnum, enableJsonOutput, isThinkingEnabled(player, cacheCallTypeEnum), llmSucceeded ? llmResult : null, llmReasoning, llmTokens));
                }

            } catch (EmptyResponseException e) {
                // 空响应：走错误处理路径（handleError 会 cancelStream 清理流式状态 + sendError 友好提示）。
                // 不复用 catch(Exception) 的"LLM 请求失败"措辞与 error 堆栈——空响应是模型空输出而非请求失败，
                // 其可观测性已由 parseSSEStream 的 warn 日志覆盖。
                String errorMsg = LLMResponseUtil.errorResponse(e.getMessage());
                if (responseHandler != null) {
                    responseHandler.handleError(errorMsg);
                }
                return errorMsg;
            } catch (Exception e) {
                // 消费静默取消标记：STOP_GENERATION 的 cancel 可能落在 execute() 阶段（连接建立期），
                // 异常走外层 catch 而非 parseSSEStream——不消费会导致标记残留，下一次真实读流错误被误判静默
                if (inFlightPlayerId != null) {
                    silentCancelRequested.remove(new SessionKey(inFlightPlayerId, inFlightSessionId));
                }
                PluginLoggerUtil.error("LLM请求", "LLM 请求失败", e);
                if (cachedDebugMode) {
                    PluginLoggerUtil.debug("LLM请求", "错误详情：{}", e.getMessage());
                }
                String errorMsg = LLMResponseUtil.errorResponse(I18nService.tr("请求失败：{}", e.getMessage()));
                if (responseHandler != null) {
                    responseHandler.handleError(errorMsg);
                }
                return errorMsg;
            } finally {
                if (enableDebugLog && cachedDebugMode) {
                    String scenario = cacheCallTypeEnum != null ? I18nService.tr(cacheCallTypeEnum.getDisplayName()) : I18nService.tr("未分类");
                    PluginLoggerUtil.debug("LLM请求", "========== API 请求结束 [场景: {}] ==========", scenario);
                }
            }
        }, FoliaCompat.getIOPool());
    }

    /**
     * 记录一次大模型调用的缓存命中率数据。
     */
    private void recordCacheMetrics(CacheCallTypeEnum callType, SSEParseResult parseResult) {
        JsonObject usage = parseResult.usage();
        int promptTokens = -1;
        if (usage != null && usage.has("prompt_tokens") && !usage.get("prompt_tokens").isJsonNull()) {
            promptTokens = usage.get("prompt_tokens").getAsInt();
        }

        CacheMetricsResult cacheResult = CacheMetricsParser.parse(usage, Math.max(promptTokens, 0));
        CacheMetricsCollector.getInstance().record(callType, cachedModel, cacheResult, Math.max(promptTokens, 0));
    }

    /**
     * 记录推理模型路径的缓存命中率数据。
     */
    private void recordThinkingModelCacheMetrics(CacheCallTypeEnum callType, String modelName, LLMResponse llmResponse, String responseBody) {
        JsonObject usage = null;
        if (llmResponse.promptTokens() >= 0) {
            try {
                JsonObject json = gson.fromJson(responseBody, JsonObject.class);
                if (json != null && json.has("usage") && !json.get("usage").isJsonNull()) {
                    usage = json.getAsJsonObject("usage");
                }
            } catch (JsonSyntaxException ignored) {
            }
        }

        CacheMetricsResult cacheResult = CacheMetricsParser.parse(usage, Math.max(llmResponse.promptTokens(), 0));
        CacheMetricsCollector.getInstance().record(callType, modelName, cacheResult, Math.max(llmResponse.promptTokens(), 0));
    }

    /**
     * 构建 SSE 流式请求体。
     *
     * @param userMessage        实际用户查询
     * @param player             触发请求的玩家；非 null 时采集画像/元数据/时间拼到 user 消息
     * @param history            历史对话记录，作为 messages[1..N]
     * @param staticSystemPrompt 系统提示词（必须纯静态，不含任何动态占位符）
     * @param knowledgeContext   知识库检索结果（null 表示无）
     * @param enableJsonOutput   是否启用 JSON 输出格式
     * @param cacheCallTypeEnum  调用类型（AI 场景标识，用于调试输出区分来源）
     * @param responseHandler    响应处理器，用来判断本次请求能否携带服务端工具；可为 null
     * @return 构建好的请求体，以及它是否声明了工具、是为哪个「接口地址 + 模型」构建的
     */
    BuiltRequest buildRequestBody(String userMessage, @Nullable Player player, Deque<ConversationManager.Message> history, String staticSystemPrompt, @Nullable String knowledgeContext, boolean enableJsonOutput, @Nullable CacheCallTypeEnum cacheCallTypeEnum, @Nullable AIResponseHandler responseHandler) {
        JsonObject requestBody = new JsonObject();
        requestBody.addProperty("model", cachedModel);
        requestBody.addProperty("temperature", cachedTemperature);
        // 始终使用流式请求，并请求流结束时返回完整 usage（含缓存 token）
        requestBody.addProperty("stream", true);
        JsonObject streamOptions = new JsonObject();
        streamOptions.addProperty("include_usage", true);
        requestBody.add("stream_options", streamOptions);

        if (enableJsonOutput) {
            JsonObject responseFormat = new JsonObject();
            responseFormat.addProperty("type", "json_object");
            requestBody.add("response_format", responseFormat);
        }

        // 思考模式治理：对默认开启思考的模型，显式关闭思考模式
        // 思考 token 与输出 token 共享 max_tokens 预算（默认 600），
        // 若不关闭，思考过程会耗尽配额导致实际输出为空
        // 门控逻辑见 isThinkingEnabled——所有 LLM 调用阶段统一受控（配置开启即同步开启）
        boolean thinkingEnabled = isThinkingEnabled(player, cacheCallTypeEnum);
        PluginLoggerUtil.debug("LLM请求", "深度思考门控：{}（场景 {}）", thinkingEnabled, cacheCallTypeEnum);
        disableThinkingIfNeeded(requestBody, thinkingEnabled);

        // 原生联网搜索：只给玩家主动发起的普通对话声明工具，由模型自己决定要不要搜，不发 tool_choice
        DeepSeekServerTools.State nativeSearchState = nativeSearchState();
        boolean nativeSearch = DeepSeekServerTools.shouldAttach(cacheCallTypeEnum, enableJsonOutput, responseHandler != null && responseHandler.allowsServerTools(), nativeSearchState);
        if (nativeSearch) {
            requestBody.add("tools", DeepSeekServerTools.toolsPayload());
        }

        // JSON 输出场景（意图识别、画像分析）不设 max_tokens，避免复杂 JSON 被截断导致解析失败
        // 自然语言输出场景（普通对话、通知、广播、问候）使用配置值，限制输出长度；
        // 带工具且开着思考时取下限，给推理与正文都留出余地
        if (!enableJsonOutput) {
            int maxTokens = nativeSearch && thinkingEnabled ? Math.max(cachedMaxTokens, NATIVE_SEARCH_THINKING_MIN_TOKENS) : cachedMaxTokens;
            requestBody.addProperty("max_tokens", maxTokens);
        }

        JsonArray messages = new JsonArray();

        // system 消息保持纯静态：玩家身份/实时状态等动态信息由 assembleUserContent 注入 user 消息，
        // 以最大化供应商侧前缀缓存命中率（system 跨玩家、跨请求字节一致）
        // 语言与思考要求指令**前置**注入（system 第 0 字节起）：意图识别 Phase1/2 的权限过滤技能列表、
        // 对话推荐的技能摘要是半静态内容（跨玩家可变）且位于静态模板之后——指令若追加在末尾会落在
        // 半静态内容之后，权限不同的玩家前缀在技能列表处断裂，指令随尾段一起不进缓存；
        // 前置注入使指令成为所有玩家共享的缓存前缀起点（指令按服务器语言静态选择，全调用通用）
        String systemPrompt = LanguageRegistry.current().languageDirective() + "\n" + staticSystemPrompt;
        JsonObject systemMessage = new JsonObject();
        systemMessage.addProperty("role", MessageRoleEnum.SYSTEM.value());
        systemMessage.addProperty("content", systemPrompt);
        messages.add(systemMessage);

        // 历史对话记录：messages[1..N]
        if (history != null && !history.isEmpty()) {
            for (ConversationManager.Message msg : history) {
                JsonObject msgObj = new JsonObject();
                msgObj.addProperty("role", msg.getRole());
                msgObj.addProperty("content", msg.getContent());
                messages.add(msgObj);
            }
        }

        // user 消息：动态上下文（画像/元数据/时间，player 为 null 时为空）+ 知识库 + 实际查询
        String userContent = assembleUserContent(userMessage, knowledgeContext, buildDynamicContext(player, cacheCallTypeEnum));
        JsonObject userMsg = new JsonObject();
        userMsg.addProperty("role", MessageRoleEnum.USER.value());
        userMsg.addProperty("content", userContent);
        messages.add(userMsg);

        requestBody.add("messages", messages);

        if (cacheCallTypeEnum != null) {
            // TODO 需手动开启的调试日志 / Debug logs requiring manual activation
//            PluginLoggerUtil.warn("LLM请求", I18nService.tr("== 提示词调试 [场景: {}] ==\n[SYSTEM]\n{}\n\n[USER]\n{}", cacheCallTypeEnum.getDisplayName(), systemPrompt, userContent));
        }
        return new BuiltRequest(requestBody, nativeSearch, cachedApiUrl, cachedModel);
    }

    /**
     * 构建好的请求体，以及它是否声明了服务端工具、是为哪个「接口地址 + 模型」构建的
     */
    record BuiltRequest(JsonObject body, boolean nativeSearch, String apiUrl, String model) {
    }

    /**
     * 组装最终 user 消息内容：动态上下文（画像+元数据+时间）+ 知识库 + 实际查询。
     *
     * @param userMessage      实际用户查询
     * @param knowledgeContext 知识库检索结果，null 或空表示无
     * @param dynamicContext   动态上下文块（画像+元数据+时间），null 或空表示无
     * @return 组装后的 user 消息内容
     */
    public static String assembleUserContent(String userMessage, @Nullable String knowledgeContext, @Nullable String dynamicContext) {
        StringBuilder sb = new StringBuilder();
        if (dynamicContext != null && !dynamicContext.isEmpty()) {
            sb.append(dynamicContext).append("\n\n");
        }
        if (knowledgeContext != null && !knowledgeContext.isEmpty()) {
            sb.append(knowledgeContext).append("\n").append(I18nService.tr("用户问题："));
        }
        sb.append(userMessage);
        return sb.toString();
    }

    /**
     * 采集玩家画像、实时元数据与当前时间，拼接为 user 消息的背景信息块。
     * <p>画像受 {@code isProfileInjectionEnabled} 开关控制；player 为 null 时返回空串。
     * 意图识别三入口（Phase 1 / Phase 2 / 续体分类）与裁决（VERDICT）**不注入**动态上下文：
     * 识别输入只含当前话语+对话历史+技能描述，画像/实时状态会诱导模型做倾向性选择且状态值在识别期到执行期之间可能已过期；
     * 裁决同理——判定需求满足度应只看执行结果与玩家原始问题，画像/实时状态会诱导倾向性裁决。
     * 日历日期不在此隔离之列（非画像/状态，仅作相对日期换算锚点）——Phase 2 与裁决的 user 内容
     * 由调用方注入一行当前时间（SkillIntentRecognizer.buildUserPromptWithDate / VerdictService）。
     * 物理隔离靠本方法 callType 短路实现（player 仍传真实值，保留思考门控能力）
     * <p>对话推荐只注入画像、**不注入实时状态**：推荐的依据是对话历史，玩家的坐标/手持/血量对「预测下一个问题」
     * 没有价值，反而成为素材——模型会顺着这些状态编出「我手上拿的钻石是什么情况」之类的推荐。
     * 画像（游戏风格、兴趣偏好）则与推荐方向直接相关，保留
     */
    private String buildDynamicContext(@Nullable Player player, @Nullable CacheCallTypeEnum callType) {
        if (player == null) {
            return "";
        }
        if (callType == CacheCallTypeEnum.INTENT_PHASE1 || callType == CacheCallTypeEnum.INTENT_PHASE2 || callType == CacheCallTypeEnum.PENDING_RESUME || callType == CacheCallTypeEnum.VERDICT || callType == CacheCallTypeEnum.FILE_APPLY) {
            return "";
        }
        StringBuilder sb = new StringBuilder();

        if (plugin.getConfigManager().isProfileInjectionEnabled()) {
            ProfileManager profileManager = plugin.getProfileManager();
            if (profileManager != null) {
                String profileSummary = profileManager.buildProfileSummary(player.getUniqueId());
                if (!profileSummary.isEmpty()) {
                    sb.append(profileSummary).append("\n\n");
                }
            }
        }

        // 玩家实时元数据（对话推荐不要，见方法注释）
        if (callType != CacheCallTypeEnum.SUGGESTION) {
            String meta = PlayerMetaCollector.collect(player);
            if (!meta.isEmpty()) {
                sb.append(meta).append("\n\n");
            }
        }

        sb.append(I18nService.tr("【当前时间（系统自动注入）】")).append(I18nService.getCurrentTimeString());
        return sb.toString();
    }

    /**
     * 深度思考门控：服主总开关 AND Mod 就绪 AND per-player 开关。
     * 所有 LLM 调用阶段（含意图识别、裁决）统一受控——配置开启即同步开启。
     * 例外：SUGGESTION（对话推荐）始终不开启——被动预测调用，玩家无等待感知，
     * 开启思考会拖慢推荐返回且思考段无展示价值。
     */
    private boolean isThinkingEnabled(@Nullable Player player, @Nullable CacheCallTypeEnum cacheCallTypeEnum) {
        if (cacheCallTypeEnum == CacheCallTypeEnum.SUGGESTION) {
            return false;
        }
        return player != null && plugin.getConfigManager().isDeepThinkingEnabled() && plugin.getModConnectionManager() != null && plugin.getModConnectionManager().isModReady(player.getUniqueId()) && plugin.getPlayerOptionManager() != null && plugin.getPlayerOptionManager().isDeepThinkingEnabled(player.getUniqueId());
    }

    /**
     * 对默认开启思考/推理模式的模型，显式关闭思考模式。
     * <p>
     * 思考 token 与输出 token 共享 max_tokens 预算，
     * MC 场景 max_tokens 较小（默认 600），思考模式会导致实际输出为空。
     * <p>
     * 参数格式分四组：
     * <ul>
     *   <li>Group 1 — {@code thinking: {type: "disabled"}} (object):
     *       MiMo, DeepSeek V4+/Flash, GLM 4.5+, Kimi K2+</li>
     *   <li>Group 2 — {@code enable_thinking: false} (boolean):
     *       Qwen3 开源 / Qwen3.5+ 商业版</li>
     *   <li>Group 3 — {@code reasoning_effort: "none"} (string):
     *       xAI Grok 4, Mistral (medium-3-5 / small)</li>
     *   <li>Group 4 — {@code thinking: "disabled"} (string):
     *       Doubao thinking/seed, MiniMax-M3</li>
     * </ul>
     * <p>
     * 不处理的模型：
     * <ul>
     *   <li>始终思考不可关闭: deepseek-reasoner, QwQ, GLM-Z1, OpenAI o-series, Gemini 2.5 Pro</li>
     *   <li>默认关闭或不支持: deepseek-chat (V3), qwen-turbo/plus, doubao-lite, glm-4-flash,
     *       gpt-4o, llama, grok-3, moonshot-v1, step-3.x, yi-lightning 等</li>
     * </ul>
     *
     * @param thinkingEnabled 玩家开启深度思考时 true——不注入关闭参数；对支持
     *                        reasoning_effort 的模型（Group 3）注入中等强度
     */
    void disableThinkingIfNeeded(JsonObject requestBody, boolean thinkingEnabled) {
        String model = cachedModel.toLowerCase(Locale.ROOT);

        // Group 3: reasoning_effort —— 唯一支持强度映射的组
        // xAI Grok 4.x 默认 low 推理；Mistral medium-3-5 / small 支持 reasoning_effort
        if (model.contains("grok-4") || model.startsWith("grok-3-mini") || model.contains("mistral-medium-3-5") || model.contains("mistral-small")) {
            // 深度思考开启 → 中等强度；关闭 → none
            requestBody.addProperty("reasoning_effort", thinkingEnabled ? "medium" : "none");
            return;
        }

        if (thinkingEnabled) {
            // 深度思考开启：不注入关闭参数（默认思考即中等语义——二元开关，无强度档）
            return;
        }

        // Group 1: thinking: {type: "disabled"} (object format)
        // MiMo、DeepSeek V4+、GLM 4.5+、Kimi K2+ 均使用此格式
        if (isThinkingObjectModel(model)) {
            JsonObject thinking = new JsonObject();
            thinking.addProperty("type", "disabled");
            requestBody.add("thinking", thinking);
            return;
        }

        // Group 2: enable_thinking: false
        // Qwen3 开源系列、Qwen3.5/3.6/3.7 商业版默认开启思考
        if (model.contains("qwen3") || model.contains("qwen-3")) {
            requestBody.addProperty("enable_thinking", false);
            return;
        }

        // Group 4: thinking: "disabled" (string format)
        // Doubao thinking/seed 系列使用字符串格式；MiniMax-M3 支持 adaptive/disabled
        if ((model.contains("doubao") && (model.contains("thinking") || model.contains("seed"))) || model.contains("minimax-m3")) {
            requestBody.addProperty("thinking", "disabled");
        }
    }

    /**
     * 判断模型是否使用 thinking: {type: "disabled"} (object) 格式
     * <p>
     * 覆盖: MiMo 全系列、DeepSeek V4+ 与 Flash、GLM 4.5+、Kimi K2+
     * <p>
     * DeepSeek Flash 默认开启思考：思考内容只在玩家开启深度思考时展示，推理还会挤占
     * {@code max_tokens} 预算，所以未开启时同样需要显式关闭。排除 reasoner — 始终思考不可关闭；
     * 排除 chat — V3.x 默认 OFF。
     */
    static boolean isThinkingObjectModel(String modelName) {
        if (modelName == null) return false;
        String model = modelName.toLowerCase(Locale.ROOT);
        // Xiaomi MiMo
        if (model.contains("mimo")) return true;
        // DeepSeek V4+ / Flash
        if (model.contains("deepseek") && (model.contains("v4") || model.contains("flash"))) return true;
        // Zhipu GLM 4.5 / 4.6 / 4.7 / 5.x (排除 glm-4-flash/air/plus/long — 不支持思考)
        if (model.contains("glm-4.5") || model.contains("glm-4.6") || model.contains("glm-4.7") || model.contains("glm-5"))
            return true;
        // Moonshot Kimi K2+ (排除 moonshot-v1 — 不支持思考)
        if (model.contains("kimi")) return true;
        return false;
    }

    /**
     * 为 admin 推理模型路径显式启用思考模式。
     * <p>
     * 按模型族注入对应的启用参数：
     * <ul>
     *   <li>thinking: {type: "enabled"} (object): DeepSeek, MiMo, GLM 4.5+, Kimi K2+</li>
     *   <li>enable_thinking: true (boolean): Qwen3 / QwQ</li>
     *   <li>reasoning_effort: "high" (string): xAI Grok 4, Mistral medium/small</li>
     *   <li>thinking: "enabled" (string): Doubao thinking/seed</li>
     * </ul>
     * 不需要显式启用的模型（始终思考）: deepseek-reasoner, QwQ, GLM-Z1, o-series
     */
    private void enableThinkingForModel(String modelName, JsonObject requestBody) {
        String model = modelName.toLowerCase(Locale.ROOT);

        // thinking: {type: "enabled"} (object format)
        if (model.contains("deepseek") || model.contains("mimo") || model.contains("kimi") || model.contains("glm-4.5") || model.contains("glm-4.6") || model.contains("glm-4.7") || model.contains("glm-5")) {
            JsonObject thinking = new JsonObject();
            thinking.addProperty("type", "enabled");
            requestBody.add("thinking", thinking);
            return;
        }

        // enable_thinking: true
        if (model.contains("qwen3") || model.contains("qwen-3")) {
            requestBody.addProperty("enable_thinking", true);
            return;
        }

        // reasoning_effort: "high"
        if (model.contains("grok-4") || model.startsWith("grok-3-mini") || model.contains("mistral-medium") || model.contains("mistral-small")) {
            requestBody.addProperty("reasoning_effort", "high");
            return;
        }

        // thinking: "enabled" (string format)
        if (model.contains("doubao") && (model.contains("thinking") || model.contains("seed"))) {
            requestBody.addProperty("thinking", "enabled");
        }
    }

    /**
     * 构建标准的 system + user 消息对
     */
    private void addSystemAndUserMessages(JsonArray messages, String systemPrompt, String userMessage) {
        JsonObject systemMsg = new JsonObject();
        systemMsg.addProperty("role", MessageRoleEnum.SYSTEM.value());
        systemMsg.addProperty("content", systemPrompt);
        messages.add(systemMsg);
        JsonObject userMsg = new JsonObject();
        userMsg.addProperty("role", MessageRoleEnum.USER.value());
        userMsg.addProperty("content", userMessage);
        messages.add(userMsg);
    }

    /**
     * 解析 SSE 流式响应
     *
     * @param response          HTTP 响应
     * @param responseHandler   响应处理器（流式回调）
     * @param playerId          发起请求的玩家 UUID（用于 STOP_GENERATION 静默取消检测；可为 null）
     * @param cacheCallTypeEnum 调用类型（生命周期钩子的事件字段）
     * @param nativeSearch      本次请求是否声明了服务端工具；声明了才解析工具活动、清理引用标记
     * @param allowEmpty        空结果是否合法。有些调用的提示词本身就允许模型「没有内容就输出空」（如对话推荐），
     *                          模型照做时不能当成错误：返回空串、不走错误处理，也不打空响应告警
     * @return 解析结果（含完整文本、最后一个 chunk 的 usage 对象、引用与思考内容）
     */
    SSEParseResult parseSSEStream(Response response, AIResponseHandler responseHandler, UUID playerId, CacheCallTypeEnum cacheCallTypeEnum, boolean nativeSearch, boolean allowEmpty) {
        ResponseBody body = response.body();
        if (body == null) {
            // 响应体为空：走 handleError 清占位符 + 提示玩家，避免卡在"正在思考中"
            String errorMsg = LLMResponseUtil.errorResponse(I18nService.tr("API 响应为空"));
            if (responseHandler != null) {
                responseHandler.handleError(errorMsg);
            }
            return new SSEParseResult(errorMsg, null, null, null);
        }

        // 预分配容量，减少扩容开销
        StringBuilder fullResponse = new StringBuilder(INITIAL_RESPONSE_CAPACITY);
        StringBuilder currentStreamMessage = new StringBuilder(INITIAL_STREAM_CAPACITY);
        // 思考内容累积（reasoning_content 流式解析）；reasoningEnded 标记正文是否已开始（触发 showReasoningEnd）
        StringBuilder currentReasoning = new StringBuilder();
        boolean reasoningEnded = false;

        // 收集原始 SSE 数据行（用于空响应时诊断）
        int chunkCount = 0;
        final Deque<String> recentRawChunks = new ArrayDeque<>(3);
        JsonObject lastUsage = null;
        // 末分片里的引用，后到的覆盖先到的
        JsonArray lastAnnotations = null;
        int searchCount = 0;

        // 使用 BufferedReader 逐行流式读取（始终使用 SSE 模式）
        try (BufferedReader reader = new BufferedReader(body.charStream(), BUFFER_SIZE)) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isEmpty()) {
                    continue;
                }

                if (line.startsWith("data: ")) {
                    String data = line.substring(6);

                    if ("[DONE]".equals(data.trim())) {
                        break;
                    }

                    chunkCount++;
                    // 保留最近 3 条原始 chunk 用于诊断
                    if (recentRawChunks.size() >= 3) recentRawChunks.pollFirst();
                    recentRawChunks.addLast(data.length() > 200 ? data.substring(0, 200) + "..." : data);

                    try {
                        JsonObject json = gson.fromJson(data, JsonObject.class);
                        if (json == null) {
                            continue;
                        }

                        // 生成失败时 HTTP 仍是 200、错误放在流里：记下来备查，正文为空会走空响应的提示
                        if (nativeSearch && json.has("error") && !json.get("error").isJsonNull()) {
                            PluginLoggerUtil.debug("LLM请求", "响应流携带 error 字段：{}", LogSnippetUtil.truncateForLog(json.get("error").toString(), 300));
                        }

                        // 捕获最后一个 chunk 的 usage 对象（用于缓存命中率统计）
                        if (json.has("usage") && !json.get("usage").isJsonNull()) {
                            lastUsage = json.getAsJsonObject("usage");
                        }

                        JsonArray choices = json.getAsJsonArray("choices");
                        if (choices != null && !choices.isEmpty()) {
                            JsonObject choice = choices.get(0).getAsJsonObject();
                            if (choice == null) {
                                continue;
                            }

                            JsonObject delta = choice.getAsJsonObject("delta");
                            // 引用与工具活动都在 content 为空的分片里，必须先于 content 读取
                            if (delta != null && delta.has("annotations") && delta.get("annotations").isJsonArray()) {
                                lastAnnotations = delta.getAsJsonArray("annotations");
                            }
                            if (nativeSearch && responseHandler != null && choice.has("server_tool_event") && choice.get("server_tool_event").isJsonObject()) {
                                ToolActivity activity = ToolActivity.fromEvent(choice.getAsJsonObject("server_tool_event"));
                                if (activity != null) {
                                    if (activity.started() && activity.isSearch()) {
                                        searchCount++;
                                    }
                                    // 钩子始终触发（面板阶段卡、执行轨迹），与是否流式无关
                                    LifecycleHookRegistry.getInstance().fireToolCall(activity.toEvent(playerId, responseHandler.getSessionId(), cacheCallTypeEnum));
                                    responseHandler.showToolActivity(activity);
                                }
                            }
                            // 思考内容增量（delta.reasoning_content）——深度思考模型在正文前输出。
                            // handler 仅流式时转发；生命周期钩子始终 fire（意图识别等静默阶段也能被捕获）
                            if (delta != null && delta.has("reasoning_content") && !delta.get("reasoning_content").isJsonNull()) {
                                String reasoningDelta = delta.get("reasoning_content").getAsString();
                                if (!reasoningDelta.isEmpty()) {
                                    currentReasoning.append(reasoningDelta);
                                    if (responseHandler != null && responseHandler.isStreamOutputEnabled()) {
                                        responseHandler.showReasoningChunk(reasoningDelta, currentReasoning.toString());
                                    }
                                    LifecycleHookRegistry.getInstance().fireReasoningChunk(new ReasoningEvent(playerId, responseHandler != null ? responseHandler.getSessionId() : 0, cacheCallTypeEnum, reasoningDelta, currentReasoning.toString()));
                                }
                            }
                            if (delta != null && delta.has("content")) {
                                JsonElement contentElement = delta.get("content");
                                if (contentElement == null || contentElement.isJsonNull()) {
                                    continue;
                                }
                                String content = contentElement.getAsString();
                                if (content.isEmpty()) {
                                    continue;
                                }
                                // 正文首次输出：如果有思考内容，通知 handler 思考结束（触发客户端折叠）
                                if (!reasoningEnded && currentReasoning.length() > 0 && responseHandler != null) {
                                    responseHandler.showReasoningEnd();
                                    reasoningEnded = true;
                                }

                                fullResponse.append(content);

                                if (responseHandler != null && responseHandler.isStreamOutputEnabled()) {
                                    currentStreamMessage.append(content);
                                    // 联网搜索的回复夹带内部标记，流式期间只给看清理过的文本
                                    String visible = nativeSearch ? CitationProcessor.forDisplay(currentStreamMessage.toString()) : currentStreamMessage.toString();
                                    responseHandler.showStreamChunk(content, visible);
                                }
                            }
                        }
                    } catch (JsonParseException e) {
                        // 忽略 JSON 解析错误，继续处理下一行
                        if (cachedDebugMode) {
                            String truncatedData = data.length() > 100 ? data.substring(0, 100) + "..." : data;
                            PluginLoggerUtil.debug("LLM请求", "JSON 解析失败：{}", truncatedData);
                        }
                    }
                }
            }
        } catch (IOException e) {
            // 玩家主动 STOP_GENERATION 的静默取消——不发 handleError（玩家已知停止），
            // 返回 §c 错误串让上层 isErrorResponse 拦截（跳过 saveToHistory/推荐/广播）
            boolean silent = playerId != null && silentCancelRequested.remove(new SessionKey(playerId, responseHandler != null ? responseHandler.getSessionId() : 0));
            if (silent) {
                PluginLoggerUtil.debug("LLM请求", "玩家 {} 主动停止生成，静默取消", playerId);
                return new SSEParseResult(LLMResponseUtil.errorResponse("stopped"), null, null, null);
            }
            if (e instanceof ConnectionShutdownException) {
                PluginLoggerUtil.debug("LLM请求", "连接被对端关闭");
            } else {
                PluginLoggerUtil.warn("LLM请求", "读取响应流失败", e);
            }
            // 走 handleError 清占位符 + 提示玩家，避免卡在"正在思考中"
            String errorMsg = LLMResponseUtil.errorResponse(I18nService.tr("读取响应失败：{}", e.getMessage()));
            if (responseHandler != null) {
                responseHandler.handleError(errorMsg);
            }
            return new SSEParseResult(errorMsg, null, null, null);
        }

        // 空响应检测：抛出异常走错误处理路径（handleError），避免玩家收到空消息，
        // 也避免上层（意图识别 / 二次分析 / 历史持久化）把降级提示误认为真实回复。
        String result = fullResponse.toString();
        if (nativeSearch) {
            // 搜索结果不会带到下一轮，真实来源要作为正文的一部分交给上层写进对话历史
            CitationProcessor.Result cited = CitationProcessor.process(result, lastAnnotations);
            result = cited.text();
            if (searchCount > 0) {
                PluginLoggerUtil.debug("LLM请求", "原生联网搜索：模型执行了 {} 次搜索", searchCount);
            }
            if (responseHandler != null) {
                responseHandler.showSources(cited.sources());
            }
        }
        // 清掉标记后可能只剩空白，同样按空响应处理
        if (result.isEmpty() || (nativeSearch && result.isBlank())) {
            if (allowEmpty) {
                // 调用方允许空结果（提示词就要求模型「没有就输出空」），直接返回空串
                return new SSEParseResult("", lastUsage, lastAnnotations, currentReasoning.toString());
            }
            PluginLoggerUtil.warn("LLM请求", I18nService.tr("LLM 返回空响应，共收到 {} 个 SSE chunk，最近原始数据: {}", chunkCount, String.join(" | ", recentRawChunks)));
            throw new EmptyResponseException(I18nService.tr("AI 暂时无法回复，请稍后再试"));
        }

        // 先缓存 totalTokens 再 showResponse——showResponse 的 STREAM_END 发送链会同步 consume，
        // 顺序颠倒会导致首次恒 -1、之后永久偏移一轮。
        cacheTotalTokens(playerId, responseHandler != null ? responseHandler.getSessionId() : 0, lastUsage);

        // 流式输出完成后，调用 showResponse() 触发 completeGeneration()
        if (responseHandler != null) {
            responseHandler.showResponse(result);
        }

        return new SSEParseResult(result, lastUsage, lastAnnotations, currentReasoning.toString());
    }

    /**
     * 按 HTTP 状态码 + 错误体产出分类提示。游戏内只展示分类提示（不含厂商原始错误），
     * 原始错误体进控制台 WARN 便于定位。
     */
    private String buildHttpErrorMessage(int code, String errorBody) {
        String providerMsg = extractProviderErrorMessage(errorBody);
        String lower = providerMsg != null ? providerMsg.toLowerCase(Locale.ROOT) : "";

        String hint;
        if (code == 400) {
            if (containsAny(lower, "model")) {
                hint = I18nService.tr("模型名称可能有误，请检查 llm.yml 的 model 配置");
            } else if (containsAny(lower, "api key", "apikey", "unauthorized", "invalid_api_key")) {
                hint = I18nService.tr("API Key 可能无效，请检查 llm.yml 的 api_key 配置");
            } else {
                hint = I18nService.tr("请求参数有误，请检查 llm.yml 的 api_url 与 model 配置");
            }
        } else if (code == 401 || code == 403) {
            hint = I18nService.tr("API Key 无效或无访问权限，请检查 llm.yml 的 api_key 配置");
        } else if (code == 404) {
            // 很多 OpenAI 兼容端点的 404 实际是模型名错误（路径对、model 不存在），先查 errorBody 区分
            if (containsAny(lower, "model")) {
                hint = I18nService.tr("模型名称可能有误，请检查 llm.yml 的 model 配置");
            } else {
                hint = I18nService.tr("API 地址可能有误，请检查 llm.yml 的 api_url 配置");
            }
        } else if (code == 429) {
            hint = I18nService.tr("请求过于频繁或账户额度不足，请稍后重试");
        } else if (code >= 500) {
            hint = I18nService.tr("AI 服务暂时不可用，请稍后重试");
        } else {
            hint = I18nService.tr("请求失败，请检查 llm.yml 配置或稍后重试");
        }

        PluginLoggerUtil.warn("LLM请求", I18nService.tr("AI 请求失败（HTTP {}）：{}。原始错误：{}", String.valueOf(code), hint, providerMsg != null && !providerMsg.isEmpty() ? providerMsg : errorBody));

        return hint + I18nService.tr("（") + "HTTP " + code + I18nService.tr("）");
    }

    /**
     * 从厂商错误响应体提取可读信息：依次尝试 {@code error.message}、{@code error}（字符串）、
     * 顶层 {@code message}；都不是则返回折叠空白并截断的原文。仅用于日志诊断。
     */
    private String extractProviderErrorMessage(String errorBody) {
        if (errorBody == null || errorBody.isEmpty()) return null;
        try {
            JsonObject json = gson.fromJson(errorBody, JsonObject.class);
            if (json != null) {
                if (json.has("error") && !json.get("error").isJsonNull()) {
                    JsonElement err = json.get("error");
                    if (err.isJsonObject()) {
                        JsonObject errObj = err.getAsJsonObject();
                        if (errObj.has("message") && errObj.get("message").isJsonPrimitive()) {
                            return errObj.get("message").getAsString();
                        }
                    } else if (err.isJsonPrimitive()) {
                        return err.getAsString();
                    }
                }
                if (json.has("message") && json.get("message").isJsonPrimitive()) {
                    return json.get("message").getAsString();
                }
            }
        } catch (JsonSyntaxException ignored) {
            // 非 JSON 错误体，走原文截断
        }
        return LogSnippetUtil.truncateForLog(errorBody, 300);
    }

    /**
     * 判断 text 是否包含任一关键字（小写匹配）
     */
    private static boolean containsAny(String text, String... keywords) {
        if (text == null || text.isEmpty()) return false;
        for (String kw : keywords) {
            if (text.contains(kw)) return true;
        }
        return false;
    }

    /**
     * 使用推理模型处理请求（非流式）
     *
     * <p>专用于服务器诊断场景，不对外开放。特性：</p>
     * <ul>
     *   <li>非流式输出（诊断报告生成到文件，无需实时流式）</li>
     *   <li>自动适配 DeepSeek-R1 ({@code thinking} 参数) / OpenAI o1-o3-o4 ({@code max_completion_tokens}，无 system 消息) 格式差异</li>
     *   <li>从响应中提取 {@code reasoning_content}（思考过程）</li>
     * </ul>
     *
     * <p>此方法为 {@link ThinkingModelCapable} 接口方法，通过 {@code instanceof ThinkingModelCapable} 检查能力。</p>
     *
     * @param systemPrompt      系统提示词
     * @param userMessage       用户消息
     * @param config            推理模型配置（API 地址、密钥、模型名等）
     * @param client            推理模型专用 HTTP 客户端（由 AdminConfigManager 提供，共享连接池）
     * @param cacheCallTypeEnum 调用类型（用于缓存命中率统计，可为 null 表示不统计）
     * @return LLM 响应（含推理过程和用量）
     * @throws LLMException 请求或解析失败时抛出
     */
    @Override
    public LLMResponse processRequestWithThinkingModel(String systemPrompt, String userMessage, ThinkingModelConfig config, OkHttpClient client, @Nullable CacheCallTypeEnum cacheCallTypeEnum) throws LLMException {
        JsonObject requestBody = new JsonObject();
        requestBody.addProperty("model", config.model());
        requestBody.addProperty("stream", false);

        // 思考模式参数：按模型族注入启用思考的参数
        enableThinkingForModel(config.model(), requestBody);

        JsonArray messages = new JsonArray();

        // 消息格式与 max_tokens 参数：按模型族适配
        // OpenAI o1/o3/o4 系列不支持 system 消息，需合并到 user 消息
        boolean isOpenAIOModel = config.model().startsWith("o1") || config.model().startsWith("o3") || config.model().startsWith("o4");
        // Doubao thinking/seed 系列使用 max_completion_tokens（不能与 max_tokens 同时设置）
        boolean isDoubaoThinkingModel = config.model().contains("doubao") && (config.model().contains("thinking") || config.model().contains("seed"));

        if (isOpenAIOModel) {
            requestBody.addProperty("max_completion_tokens", config.maxTokens());
            // o 系列：显式请求推理摘要（默认可能不返回 reasoning.summary 文本，需声明 summary 参数）
            JsonObject reasoning = new JsonObject();
            reasoning.addProperty("effort", "medium");
            reasoning.addProperty("summary", "auto");
            requestBody.add("reasoning", reasoning);
            // o 系列：system 消息合并到 user 消息（不支持 system role）
            JsonObject userMsg = new JsonObject();
            userMsg.addProperty("role", MessageRoleEnum.USER.value());
            userMsg.addProperty("content", systemPrompt + "\n\n" + userMessage);
            messages.add(userMsg);
        } else if (isDoubaoThinkingModel) {
            requestBody.addProperty("max_completion_tokens", config.maxTokens());
            addSystemAndUserMessages(messages, systemPrompt, userMessage);
        } else {
            requestBody.addProperty("max_tokens", config.maxTokens());
            addSystemAndUserMessages(messages, systemPrompt, userMessage);
        }
        requestBody.add("messages", messages);

        Request request = new Request.Builder().url(config.apiUrl()).addHeader("Authorization", "Bearer " + config.apiKey()).addHeader("Content-Type", "application/json").post(RequestBody.create(requestBody.toString(), MediaType.parse("application/json"))).build();

        try (Response response = client.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                String errorBody = response.body() != null ? response.body().string() : "unknown";
                throw new LLMException(I18nService.tr("推理模型请求失败: HTTP {}", response.code()));
            }

            ResponseBody body = response.body();
            if (body == null) {
                throw new LLMException(I18nService.tr("推理模型响应为空"));
            }

            String responseBody = body.string();
            LLMResponse llmResponse = parseThinkingModelResponse(responseBody);
            if (cacheCallTypeEnum != null) {
                recordThinkingModelCacheMetrics(cacheCallTypeEnum, config.model(), llmResponse, responseBody);
            }
            return llmResponse;
        } catch (IOException e) {
            throw new LLMException(I18nService.tr("推理模型请求异常: {}", e.getMessage()), e);
        }
    }

    /**
     * 解析推理模型响应（提取 content + reasoning_content + usage）
     */
    private LLMResponse parseThinkingModelResponse(String responseBody) throws LLMException {
        try {
            JsonObject json = gson.fromJson(responseBody, JsonObject.class);
            if (json == null) {
                throw new LLMException(I18nService.tr("响应 JSON 为空"));
            }

            JsonArray choices = json.getAsJsonArray("choices");
            if (choices == null || choices.isEmpty()) {
                throw new LLMException(I18nService.tr("响应中无 choices"));
            }

            JsonObject choice = choices.get(0).getAsJsonObject();
            JsonObject message = choice.getAsJsonObject("message");
            if (message == null) {
                throw new LLMException(I18nService.tr("响应中无 message"));
            }

            String content = message.has("content") && !message.get("content").isJsonNull() ? message.get("content").getAsString() : "";

            // 提取推理过程：
            // - DeepSeek-R1 等使用 message.reasoning_content（字符串）
            // - OpenAI o 系列使用 message.reasoning.summary[]（需在请求时带 summary 参数才会返回）
            String reasoningContent = null;
            if (message.has("reasoning_content") && !message.get("reasoning_content").isJsonNull()) {
                reasoningContent = message.get("reasoning_content").getAsString();
            } else if (message.has("reasoning") && message.get("reasoning").isJsonObject()) {
                reasoningContent = extractOpenAIReasoningSummary(message.getAsJsonObject("reasoning"));
            }

            int promptTokens = -1;
            int completionTokens = -1;
            if (json.has("usage") && !json.get("usage").isJsonNull()) {
                JsonObject usage = json.getAsJsonObject("usage");
                if (usage.has("prompt_tokens")) promptTokens = usage.get("prompt_tokens").getAsInt();
                if (usage.has("completion_tokens")) completionTokens = usage.get("completion_tokens").getAsInt();
            }

            return new LLMResponse(content, reasoningContent, promptTokens, completionTokens);
        } catch (LLMException e) {
            throw e;
        } catch (Exception e) {
            throw new LLMException(I18nService.tr("解析推理模型响应失败: {}", e.getMessage()), e);
        }
    }

    /**
     * 提取 OpenAI o 系列的推理摘要（{@code message.reasoning.summary[]}）。
     *
     * <p>o 系列的 summary 是一组 {@code {type, text}} 对象，按顺序拼接为可读文本。
     * 需在请求时声明 {@code reasoning.summary} 参数，响应中才会包含此字段。</p>
     *
     * @param reasoning message.reasoning 对象
     * @return 拼接后的摘要文本；无摘要时返回 null
     */
    private String extractOpenAIReasoningSummary(JsonObject reasoning) {
        if (reasoning == null || !reasoning.has("summary") || !reasoning.get("summary").isJsonArray()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (var el : reasoning.getAsJsonArray("summary")) {
            if (!el.isJsonObject()) continue;
            JsonObject item = el.getAsJsonObject();
            if (item.has("text") && !item.get("text").isJsonNull()) {
                if (!sb.isEmpty()) sb.append("\n");
                sb.append(item.get("text").getAsString());
            }
        }
        return !sb.isEmpty() ? sb.toString() : null;
    }

    @Override
    public void shutdown() {
        try {
            httpClient.dispatcher().cancelAll();

            httpClient.dispatcher().executorService().shutdown();

            if (!httpClient.dispatcher().executorService().awaitTermination(5, TimeUnit.SECONDS)) {
                PluginLoggerUtil.warn("I/O线程池", "HTTP客户端未能在5秒内完全关闭,强制关闭");
                httpClient.dispatcher().executorService().shutdownNow();
            }

            httpClient.connectionPool().evictAll();

            PluginLoggerUtil.info("I/O线程池", "HTTP连接池已关闭");
        } catch (Exception e) {
            PluginLoggerUtil.error("I/O线程池", "关闭HTTP客户端时发生错误", e);
        }
    }
}
