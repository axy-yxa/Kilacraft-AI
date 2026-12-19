package com.zm.kilacraftAI.llm;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.enums.CacheCallTypeEnum;
import com.zm.kilacraftAI.common.exception.EmptyResponseException;
import com.zm.kilacraftAI.common.exception.LLMException;
import com.zm.kilacraftAI.config.ConfigManager;
import com.zm.kilacraftAI.handler.AIResponseHandler;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.io.StringReader;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Deque;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * GenericLLMProvider 单元测试。
 *
 * <p>聚焦 M5（o 系列 reasoning 解析）与 H4（parseSSEStream 空响应抛 EmptyResponseException）。
 * 通过反射调用 private 方法，避开 HTTP/线程池依赖。</p>
 *
 * @author Zm_Mmm
 * @since 2026-06-16
 */
class GenericLLMProviderTest {

    // 共享实例：GenericLLMProvider 构造时创建 OkHttpClient 线程池，每测试新建会耗尽线程
    private static GenericLLMProvider provider;
    private static MockedStatic<KilacraftAI> staticMock;

    @BeforeAll
    static void setUp() {
        ConfigManager cm = mock(ConfigManager.class);
        when(cm.getLanguageDirective()).thenReturn(ConfigManager.LANGUAGE_DIRECTIVE_ZH);
        KilacraftAI plugin = mock(KilacraftAI.class);
        when(plugin.getConfigManager()).thenReturn(cm);
        when(plugin.getLogger()).thenReturn(Logger.getGlobal());
        staticMock = mockStatic(KilacraftAI.class);
        staticMock.when(KilacraftAI::getInstance).thenReturn(plugin);
        provider = new GenericLLMProvider();
    }

    @AfterAll
    static void tearDown() {
        staticMock.close();
        if (provider != null) provider.shutdown();
    }

    private LLMResponse parseThinking(String body) throws Throwable {
        Method m = GenericLLMProvider.class.getDeclaredMethod("parseThinkingModelResponse", String.class);
        m.setAccessible(true);
        try {
            return (LLMResponse) m.invoke(provider, body);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    private String parseSSE(Response response, AIResponseHandler handler) throws Throwable {
        Method m = GenericLLMProvider.class.getDeclaredMethod("parseSSEStream", Response.class, AIResponseHandler.class, java.util.UUID.class,
            com.zm.kilacraftAI.common.enums.CacheCallTypeEnum.class, boolean.class, boolean.class);
        m.setAccessible(true);
        try {
            // 不带服务端工具、不允许空结果：与普通对话以外的调用一致
            Object raw = m.invoke(provider, response, handler, null, null, false, false);
            // SSEParseResult is a private record; extract content via reflection
            return (String) raw.getClass().getMethod("content").invoke(raw);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    private Response mockResponse(String sseText) {
        ResponseBody body = mock(ResponseBody.class);
        when(body.charStream()).thenReturn(new StringReader(sseText));
        Response response = mock(Response.class);
        when(response.body()).thenReturn(body);
        return response;
    }

    private AIResponseHandler noopHandler() {
        return new AIResponseHandler() {
            @Override public UUID getPlayerId() { return null; }
            @Override public String getPlayerName() { return "test"; }
            @Override public void showResponse(String response) { }
            @Override public void showStreamChunk(String chunk, String currentMessage) { }
            @Override public void handleError(String errorMessage) { }
            @Override public boolean isStreamOutputEnabled() { return false; }
        };
    }

    // ========== M5: reasoning 解析 ==========

    @Test
    @DisplayName("DeepSeek 风格 reasoning_content 提取")
    void deepSeekReasoningContent() throws Throwable {
        String body = "{\"choices\":[{\"message\":{\"content\":\"答案\",\"reasoning_content\":\"思考过程\"}}],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":20}}";
        LLMResponse r = parseThinking(body);
        assertEquals("答案", r.content());
        assertEquals("思考过程", r.reasoningContent());
        assertTrue(r.hasReasoning());
        assertEquals(10, r.promptTokens());
        assertEquals(20, r.completionTokens());
    }

    @Test
    @DisplayName("OpenAI o 系列 reasoning.summary 拼接（M5 核心修复）")
    void openAISeriesSummaryConcatenated() throws Throwable {
        String body = "{\"choices\":[{\"message\":{\"content\":\"ans\",\"reasoning\":{\"summary\":[{\"type\":\"summary_text\",\"text\":\"step1\"},{\"text\":\"step2\"}]}}}]}";
        LLMResponse r = parseThinking(body);
        assertEquals("ans", r.content());
        assertEquals("step1\nstep2", r.reasoningContent());
        assertTrue(r.hasReasoning());
    }

    @Test
    @DisplayName("无 reasoning 字段 → reasoningContent=null")
    void noReasoningField() throws Throwable {
        String body = "{\"choices\":[{\"message\":{\"content\":\"ans\"}}]}";
        LLMResponse r = parseThinking(body);
        assertEquals("ans", r.content());
        assertNull(r.reasoningContent());
        assertFalse(r.hasReasoning());
    }

    @Test
    @DisplayName("reasoning.summary 为空数组 → reasoningContent=null")
    void emptySummaryReturnsNull() throws Throwable {
        String body = "{\"choices\":[{\"message\":{\"content\":\"ans\",\"reasoning\":{\"summary\":[]}}}]}";
        LLMResponse r = parseThinking(body);
        assertNull(r.reasoningContent());
    }

    @Test
    @DisplayName("reasoning 对象无 summary 字段 → reasoningContent=null")
    void reasoningWithoutSummary() throws Throwable {
        String body = "{\"choices\":[{\"message\":{\"content\":\"ans\",\"reasoning\":{\"effort\":\"medium\"}}}]}";
        LLMResponse r = parseThinking(body);
        assertNull(r.reasoningContent());
    }

    @Test
    @DisplayName("无 choices → 抛 LLMException")
    void noChoicesThrowsLLMException() {
        assertThrows(LLMException.class, () -> parseThinking("{}"));
    }

    @Test
    @DisplayName("有 choices 但无 message → 抛 LLMException")
    void noMessageThrowsLLMException() {
        assertThrows(LLMException.class, () -> parseThinking("{\"choices\":[{}]}"));
    }

    // ========== H4: parseSSEStream 空响应 ==========

    @Test
    @DisplayName("空响应（无 data 行）→ 抛 EmptyResponseException（H4 核心修复）")
    void emptyResponseThrowsEmptyResponseException() {
        Response response = mockResponse("");
        assertThrows(EmptyResponseException.class, () -> parseSSE(response, noopHandler()));
    }

    @Test
    @DisplayName("仅 [DONE] 无 content → 抛 EmptyResponseException")
    void onlyDoneThrows() {
        Response response = mockResponse("data: [DONE]\n\n");
        assertThrows(EmptyResponseException.class, () -> parseSSE(response, noopHandler()));
    }

    @Test
    @DisplayName("正常 SSE 流 → 返回非空 content")
    void normalStreamReturnsContent() throws Throwable {
        String sse = "data: {\"choices\":[{\"delta\":{\"content\":\"hello\"}}]}\n\n"
                   + "data: [DONE]\n\n";
        Response response = mockResponse(sse);
        String result = parseSSE(response, noopHandler());
        assertFalse(result.isEmpty(), "正常响应应返回非空内容");
        assertEquals("hello", result);
    }

    @Test
    @DisplayName("body=null → 返回错误提示（不抛异常）")
    void nullBodyReturnsErrorMsg() throws Throwable {
        Response response = mock(Response.class);
        when(response.body()).thenReturn(null);
        String result = parseSSE(response, noopHandler());
        assertNotNull(result);
        assertTrue(result.contains("§c"), "应返回带颜色码的错误提示");
    }

    // ========== isThinkingEnabled 门控 ==========

    @Test
    void suggestionNeverThinksEvenWhenEnabled() throws Throwable {
        // 对话推荐（SUGGESTION）恒不开启思考（产品决策 2026-08-11：被动预测无等待感知）
        KilacraftAI plugin = KilacraftAI.getInstance();
        com.zm.kilacraftAI.config.ConfigManager cm = plugin.getConfigManager();
        when(cm.isDeepThinkingEnabled()).thenReturn(true); // 总开关开启
        org.bukkit.entity.Player player = mock(org.bukkit.entity.Player.class);
        when(player.getUniqueId()).thenReturn(java.util.UUID.randomUUID());

        Method m = GenericLLMProvider.class.getDeclaredMethod("isThinkingEnabled",
                org.bukkit.entity.Player.class, com.zm.kilacraftAI.common.enums.CacheCallTypeEnum.class);
        m.setAccessible(true);
        // 即使总开关+per-player 全开，SUGGESTION 也强制关闭
        assertFalse((Boolean) m.invoke(provider, player, com.zm.kilacraftAI.common.enums.CacheCallTypeEnum.SUGGESTION));
    }

    // ========== disableThinkingIfNeeded ==========

    private void invokeDisableThinking(String model, com.google.gson.JsonObject body) throws Throwable {
        var f = GenericLLMProvider.class.getDeclaredField("cachedModel");
        f.setAccessible(true);
        f.set(provider, model);
        Method m = GenericLLMProvider.class.getDeclaredMethod("disableThinkingIfNeeded", com.google.gson.JsonObject.class, boolean.class);
        m.setAccessible(true);
        m.invoke(provider, body, false);
    }

    @Test @DisplayName("disableThinking: Group1 — MiMo/DeepSeekV4/GLM4.5/Kimi → object enabled")
    void disableThinkingGroup1() throws Throwable {
        com.google.gson.JsonObject body = new com.google.gson.JsonObject();
        invokeDisableThinking("mimo-123", body);
        assertEquals("disabled", body.getAsJsonObject("thinking").get("type").getAsString());
    }

    @Test @DisplayName("disableThinking: Group2 — Qwen3 → enable_thinking=false")
    void disableThinkingGroup2() throws Throwable {
        com.google.gson.JsonObject body = new com.google.gson.JsonObject();
        invokeDisableThinking("qwen3-turbo", body);
        assertFalse(body.get("enable_thinking").getAsBoolean());
    }

    @Test @DisplayName("disableThinking: Group3 — Grok-4 → reasoning_effort=none")
    void disableThinkingGroup3() throws Throwable {
        com.google.gson.JsonObject body = new com.google.gson.JsonObject();
        invokeDisableThinking("grok-4-mini", body);
        assertEquals("none", body.get("reasoning_effort").getAsString());
    }

    @Test @DisplayName("disableThinking: Group4 — Doubao → thinking=disabled")
    void disableThinkingGroup4() {
        assertDoesNotThrow(() -> {
            com.google.gson.JsonObject body = new com.google.gson.JsonObject();
            invokeDisableThinking("doubao-thinking-pro", body);
            assertEquals("disabled", body.get("thinking").getAsString());
        });
    }

    @Test @DisplayName("disableThinking: 默认关闭的模型（deepseek-chat/gpt-4o）→ 不注入参数")
    void disableThinkingNoOp() throws Throwable {
        com.google.gson.JsonObject body = new com.google.gson.JsonObject();
        invokeDisableThinking("deepseek-chat", body);
        assertEquals(0, body.size()); // 无任何参数注入
    }

    // ========== disableThinkingIfNeeded 深度思考开启（thinkingEnabled=true） ==========

    private void invokeDisableThinkingEnabled(String model, com.google.gson.JsonObject body) throws Throwable {
        var f = GenericLLMProvider.class.getDeclaredField("cachedModel");
        f.setAccessible(true);
        f.set(provider, model);
        Method m = GenericLLMProvider.class.getDeclaredMethod("disableThinkingIfNeeded", com.google.gson.JsonObject.class, boolean.class);
        m.setAccessible(true);
        m.invoke(provider, body, true);
    }

    @Test @DisplayName("深度思考开启: Group1（DeepSeek V4）→ 不注入关闭参数（模型默认思考）")
    void thinkingEnabledGroup1() throws Throwable {
        com.google.gson.JsonObject body = new com.google.gson.JsonObject();
        invokeDisableThinkingEnabled("deepseek-v4", body);
        assertFalse(body.has("thinking"), "深度思考开启时不应注入 thinking disabled");
    }

    @Test @DisplayName("深度思考开启: Group2（Qwen3）→ 不注入 enable_thinking=false")
    void thinkingEnabledGroup2() throws Throwable {
        com.google.gson.JsonObject body = new com.google.gson.JsonObject();
        invokeDisableThinkingEnabled("qwen3-turbo", body);
        assertFalse(body.has("enable_thinking"), "深度思考开启时不应注入 enable_thinking=false");
    }

    @Test @DisplayName("深度思考开启: Group3（Grok-4）→ 注入 reasoning_effort=medium（中等强度）")
    void thinkingEnabledGroup3() throws Throwable {
        com.google.gson.JsonObject body = new com.google.gson.JsonObject();
        invokeDisableThinkingEnabled("grok-4-mini", body);
        assertEquals("medium", body.get("reasoning_effort").getAsString(),
                "深度思考开启时 Grok 应注入 reasoning_effort=medium（§5.7 thinkingLevel=1 语义）");
    }

    @Test @DisplayName("深度思考开启: 非分组模型（deepseek-chat）→ 不注入任何参数（静默 no-op）")
    void thinkingEnabledNoOp() throws Throwable {
        com.google.gson.JsonObject body = new com.google.gson.JsonObject();
        invokeDisableThinkingEnabled("deepseek-chat", body);
        assertEquals(0, body.size());
    }

    // ========== enableThinkingForModel ==========

    private void invokeEnableThinking(String model, com.google.gson.JsonObject body) throws Throwable {
        Method m = GenericLLMProvider.class.getDeclaredMethod("enableThinkingForModel", String.class, com.google.gson.JsonObject.class);
        m.setAccessible(true);
        m.invoke(provider, model, body);
    }

    @Test @DisplayName("enableThinking: DeepSeek → object enabled")
    void enableThinkingDeepSeek() throws Throwable {
        com.google.gson.JsonObject body = new com.google.gson.JsonObject();
        invokeEnableThinking("deepseek-v4", body);
        assertEquals("enabled", body.getAsJsonObject("thinking").get("type").getAsString());
    }

    @Test @DisplayName("enableThinking: Qwen3 → enable_thinking=true")
    void enableThinkingQwen3() throws Throwable {
        com.google.gson.JsonObject body = new com.google.gson.JsonObject();
        invokeEnableThinking("qwen3-max", body);
        assertTrue(body.get("enable_thinking").getAsBoolean());
    }

    @Test @DisplayName("enableThinking: Grok-4 → reasoning_effort=high")
    void enableThinkingGrok4() throws Throwable {
        com.google.gson.JsonObject body = new com.google.gson.JsonObject();
        invokeEnableThinking("grok-4", body);
        assertEquals("high", body.get("reasoning_effort").getAsString());
    }

    @Test @DisplayName("enableThinking: Doubao → thinking=enabled")
    void enableThinkingDoubao() {
        assertDoesNotThrow(() -> {
            com.google.gson.JsonObject body = new com.google.gson.JsonObject();
            invokeEnableThinking("doubao-thinking-pro", body);
            assertEquals("enabled", body.get("thinking").getAsString());
        });
    }

    @Test @DisplayName("enableThinking: 始终思考模型（deepseek-reasoner/o-series）→ 不注入")
    void enableThinkingNoOp() throws Throwable {
        com.google.gson.JsonObject body = new com.google.gson.JsonObject();
        invokeEnableThinking("o1", body);
        assertEquals(0, body.size());
    }

    @Test @DisplayName("兼容旧版思考模型后启用 DeepSeek V4 思考模式")
    void resolveLegacyThinkingModel() throws Throwable {
        com.google.gson.JsonObject body = new com.google.gson.JsonObject();
        String model = LLMCompatibilityResolver.resolveModel("deepseek-reasoner");
        assertEquals("deepseek-v4-pro", model);
        invokeEnableThinking(model, body);
        assertEquals("enabled", body.getAsJsonObject("thinking").get("type").getAsString());
    }

    // ========== buildRequestBody ==========

    private com.google.gson.JsonObject invokeBuild(String userMsg, boolean jsonMode) throws Throwable {
        // buildRequestBody 内部调 disableThinkingIfNeeded → 需要 cachedModel 非空
        var f = GenericLLMProvider.class.getDeclaredField("cachedModel");
        f.setAccessible(true);
        f.set(provider, "deepseek-chat");
        Method m = GenericLLMProvider.class.getDeclaredMethod("buildRequestBody",
            String.class, org.bukkit.entity.Player.class, java.util.Deque.class, String.class, String.class, boolean.class, com.zm.kilacraftAI.common.enums.CacheCallTypeEnum.class,
            AIResponseHandler.class);
        m.setAccessible(true);
        // player 传 null：跳过动态上下文采集，仅测顶层 body 字段
        return ((GenericLLMProvider.BuiltRequest) m.invoke(provider, userMsg, null, new java.util.ArrayDeque<>(),
            "system-prompt", null, jsonMode, null, null)).body();
    }

    @Test @DisplayName("buildRequestBody: JSON 模式 → response_format + 不设 max_tokens")
    void buildBodyJsonMode() throws Throwable {
        com.google.gson.JsonObject body = invokeBuild("query", true);
        assertEquals("deepseek-chat", body.get("model").getAsString());
        assertEquals("json_object", body.getAsJsonObject("response_format").get("type").getAsString());
        assertNull(body.get("max_tokens"), "JSON 模式不设 max_tokens"); // 已被 Gson 忽略
        assertTrue(body.get("stream").getAsBoolean());
    }

    @Test @DisplayName("buildRequestBody: 非 JSON 模式 → 无 response_format + 有 max_tokens")
    void buildBodyNormalMode() throws Throwable {
        com.google.gson.JsonObject body = invokeBuild("hello", false);
        assertFalse(body.has("response_format"));
        assertNotNull(body.get("max_tokens"));
    }

    // ========== messages 结构（缓存命中率优化回归网）==========
    // 验证 system 消息纯静态、动态内容下沉 user 消息的核心不变量。
    // 用 player=null 路径（不采集玩家元数据，规避 Bukkit 依赖），聚焦结构而非元数据内容。

    /**
     * 构造 messages 数组：player=null、可指定 systemPrompt / knowledgeContext / history。
     */
    private com.google.gson.JsonArray buildMessages(String systemPrompt, String knowledgeContext,
                                                    java.util.Deque<com.zm.kilacraftAI.service.conversation.ConversationManager.Message> history) throws Exception {
        setCached("cachedModel", "m");
        setCached("cachedTemperature", 0.5);
        setCached("cachedMaxTokens", 600);
        Method m = GenericLLMProvider.class.getDeclaredMethod("buildRequestBody",
            String.class, org.bukkit.entity.Player.class, java.util.Deque.class, String.class, String.class, boolean.class, com.zm.kilacraftAI.common.enums.CacheCallTypeEnum.class,
            AIResponseHandler.class);
        m.setAccessible(true);
        com.google.gson.JsonObject body = ((GenericLLMProvider.BuiltRequest) m.invoke(provider,
            "用户的问题", null, history, systemPrompt, knowledgeContext, false, null, null)).body();
        return body.getAsJsonArray("messages");
    }

    @Test @DisplayName("messages 结构: system 纯静态原样透传（不替换任何占位符）+ 语言指令前置；user 含查询；player=null 不注入动态上下文")
    void messagesStructurePlayerNull() throws Exception {
        com.google.gson.JsonArray messages = buildMessages("人格设定", null, null);
        assertEquals(2, messages.size(), "无历史时 system+user 两条");

        com.google.gson.JsonObject system = messages.get(0).getAsJsonObject();
        assertEquals("system", system.get("role").getAsString());
        assertEquals(ConfigManager.LANGUAGE_DIRECTIVE_ZH + "\n人格设定", system.get("content").getAsString(),
            "system 消息原样透传，不替换任何占位符（玩家信息由 user 消息注入），语言与思考要求指令前置注入（缓存前缀起点）");

        com.google.gson.JsonObject user = messages.get(1).getAsJsonObject();
        assertEquals("user", user.get("role").getAsString());
        assertEquals("用户的问题", user.get("content").getAsString(),
            "player=null 不注入动态上下文，user 仅含实际查询");
    }

    @Test @DisplayName("messages 结构: KB 命中时拼到 user 消息、紧贴查询之前")
    void messagesStructureKnowledgeContext() throws Exception {
        com.google.gson.JsonArray messages = buildMessages("sys", "KB片段", null);
        com.google.gson.JsonObject user = messages.get(1).getAsJsonObject();
        String content = user.get("content").getAsString();
        assertTrue(content.startsWith("KB片段"), "KB 应拼在 user 头部");
        assertTrue(content.contains("用户的问题"), "实际查询在 KB 之后");
    }

    @Test @DisplayName("messages 结构: history 作为 messages[1..N] 夹在 system 与 user 之间，顺序保留")
    void messagesStructureHistoryOrder() throws Exception {
        java.util.Deque<com.zm.kilacraftAI.service.conversation.ConversationManager.Message> history = new java.util.ArrayDeque<>();
        history.addLast(new com.zm.kilacraftAI.service.conversation.ConversationManager.Message("user", "第一轮问"));
        history.addLast(new com.zm.kilacraftAI.service.conversation.ConversationManager.Message("assistant", "第一轮答"));

        com.google.gson.JsonArray messages = buildMessages("sys", null, history);
        assertEquals(4, messages.size(), "system + 2 history + user");

        assertEquals("system", messages.get(0).getAsJsonObject().get("role").getAsString());
        assertEquals("user", messages.get(1).getAsJsonObject().get("role").getAsString());
        assertEquals("第一轮问", messages.get(1).getAsJsonObject().get("content").getAsString());
        assertEquals("assistant", messages.get(2).getAsJsonObject().get("role").getAsString());
        assertEquals("第一轮答", messages.get(2).getAsJsonObject().get("content").getAsString());
        assertEquals("user", messages.get(3).getAsJsonObject().get("role").getAsString());
    }

    @Test
    @DisplayName("畸形 SSE 行被跳过，正常行仍解析")
    void malformedLineSkipped() throws Throwable {
        String sse = "data: not-a-json\n\n"
                   + "data: {\"choices\":[{\"delta\":{\"content\":\"ok\"}}]}\n\n"
                   + "data: [DONE]\n\n";
        Response response = mockResponse(sse);
        String result = parseSSE(response, noopHandler());
        assertEquals("ok", result);
    }

    // ========== helpers ==========

    private void setCached(String field, Object val) throws Exception {
        java.lang.reflect.Field f = GenericLLMProvider.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(provider, val);
    }

    private void invokeDisableThinking(com.google.gson.JsonObject body, String model) throws Exception {
        setCached("cachedModel", model);
        java.lang.reflect.Method m = GenericLLMProvider.class.getDeclaredMethod("disableThinkingIfNeeded", com.google.gson.JsonObject.class, boolean.class);
        m.setAccessible(true);
        m.invoke(provider, body, false);
    }

    private void invokeEnableThinking(com.google.gson.JsonObject body, String model) throws Exception {
        java.lang.reflect.Method m = GenericLLMProvider.class.getDeclaredMethod("enableThinkingForModel", String.class, com.google.gson.JsonObject.class);
        m.setAccessible(true);
        m.invoke(provider, model, body);
    }

    @SuppressWarnings("unchecked")
    private com.google.gson.JsonObject invokeBuildRequest(boolean enableJson) throws Exception {
        setCached("cachedModel", "m");
        setCached("cachedTemperature", 0.5);
        setCached("cachedMaxTokens", 600);
        java.lang.reflect.Method m = GenericLLMProvider.class.getDeclaredMethod(
            "buildRequestBody", String.class, org.bukkit.entity.Player.class, java.util.Deque.class, String.class, String.class, boolean.class, com.zm.kilacraftAI.common.enums.CacheCallTypeEnum.class,
            AIResponseHandler.class);
        m.setAccessible(true);
        // player 传 null：跳过动态上下文采集，仅测顶层 body 字段
        return ((GenericLLMProvider.BuiltRequest) m.invoke(provider, "hello", null,
            new java.util.ArrayDeque<com.zm.kilacraftAI.service.conversation.ConversationManager.Message>(),
            "sys", null, enableJson, null, null)).body();
    }

    // ========== disableThinkingIfNeeded（4 组参数格式 + 默认不处理）==========

    @Test
    @DisplayName("disableThinking: DeepSeek V4/MiMo/GLM4.5/Kimi → thinking:{type:disabled}（object）")
    void disableThinkingObjectGroup() throws Exception {
        for (String model : new String[]{"deepseek-v4", "mimo-7b", "glm-4.5", "kimi-k2"}) {
            com.google.gson.JsonObject body = new com.google.gson.JsonObject();
            invokeDisableThinking(body, model);
            assertEquals("disabled", body.getAsJsonObject("thinking").get("type").getAsString(),
                "模型 " + model + " 应注入 thinking:{type:disabled}");
        }
    }

    @Test
    @DisplayName("disableThinking: Qwen3 → enable_thinking:false")
    void disableThinkingQwen3() throws Exception {
        com.google.gson.JsonObject body = new com.google.gson.JsonObject();
        invokeDisableThinking(body, "qwen3-235b");
        assertFalse(body.get("enable_thinking").getAsBoolean());
    }

    @Test
    @DisplayName("disableThinking: Grok4 → reasoning_effort:none")
    void disableThinkingGrok4() throws Exception {
        com.google.gson.JsonObject body = new com.google.gson.JsonObject();
        invokeDisableThinking(body, "grok-4");
        assertEquals("none", body.get("reasoning_effort").getAsString());
    }

    @Test
    @DisplayName("disableThinking: Doubao thinking/MiniMax → thinking:\"disabled\"（string）")
    void disableThinkingStringGroup() throws Exception {
        com.google.gson.JsonObject b1 = new com.google.gson.JsonObject();
        invokeDisableThinking(b1, "doubao-thinking");
        assertEquals("disabled", b1.get("thinking").getAsString());

        com.google.gson.JsonObject b2 = new com.google.gson.JsonObject();
        invokeDisableThinking(b2, "minimax-m3");
        assertEquals("disabled", b2.get("thinking").getAsString());
    }

    @Test
    @DisplayName("disableThinking: gpt-4o 等默认关闭模型 → 不注入任何参数")
    void disableThinkingDefaultNoOp() throws Exception {
        com.google.gson.JsonObject body = new com.google.gson.JsonObject();
        invokeDisableThinking(body, "gpt-4o");
        assertFalse(body.has("thinking"));
        assertFalse(body.has("enable_thinking"));
        assertFalse(body.has("reasoning_effort"));
    }

    // ========== buildRequestBody ==========

    @Test
    @DisplayName("buildRequestBody: JSON 模式 → response_format + 不设 max_tokens + stream")
    void buildRequestJsonMode() throws Exception {
        com.google.gson.JsonObject body = invokeBuildRequest(true);
        assertTrue(body.has("response_format"));
        assertEquals("json_object", body.getAsJsonObject("response_format").get("type").getAsString());
        assertFalse(body.has("max_tokens"), "JSON 模式不设 max_tokens 避免截断");
        assertTrue(body.get("stream").getAsBoolean());
        assertTrue(body.getAsJsonObject("stream_options").get("include_usage").getAsBoolean());
        assertEquals("m", body.get("model").getAsString());
        assertEquals(0.5, body.get("temperature").getAsDouble(), 0.001);
    }

    @Test
    @DisplayName("buildRequestBody: 普通模式 → max_tokens + 无 response_format")
    void buildRequestNormalMode() throws Exception {
        com.google.gson.JsonObject body = invokeBuildRequest(false);
        assertFalse(body.has("response_format"));
        assertTrue(body.has("max_tokens"));
        assertEquals(600, body.get("max_tokens").getAsInt());
    }

    // ========== parseSSEStream 补充 ==========

    @Test
    @DisplayName("parseSSE: 读取流抛 IOException → 返回错误提示（不抛）")
    void parseSSEIOExceptionReturnsError() throws Throwable {
        ResponseBody body = mock(ResponseBody.class);
        // charStream() 不声明 throws，无法 thenThrow(checked)；用匿名 Reader 在 read 时抛
        when(body.charStream()).thenReturn(new java.io.Reader() {
            @Override
            public int read(char[] cbuf, int off, int len) throws java.io.IOException {
                throw new java.io.IOException("net error");
            }
            @Override
            public void close() {
            }
        });
        Response response = mock(Response.class);
        when(response.body()).thenReturn(body);
        String result = parseSSE(response, noopHandler());
        assertTrue(result.contains("§c"));
    }

    @Test
    @DisplayName("parseSSE: usage-only 结束块不影响已解析内容")
    void parseSSEUsageOnlyChunkPreservesContent() throws Throwable {
        String sse = "data: {\"choices\":[{\"delta\":{\"content\":\"ok\"}}]}\n\n"
                   + "data: {\"choices\":[],\"usage\":{\"prompt_tokens\":100,\"prompt_tokens_details\":{\"cached_tokens\":80}}}\n\n"
                   + "data: [DONE]\n\n";

        assertEquals("ok", parseSSE(mockResponse(sse), noopHandler()));
    }

    @Test
    @DisplayName("parseSSE: 流式 handler 开启时，showStreamChunk 被回调")
    void parseSSEStreamCallbackInvoked() throws Throwable {
        StringBuilder seen = new StringBuilder();
        AIResponseHandler handler = new AIResponseHandler() {
            @Override public UUID getPlayerId() { return null; }
            @Override public String getPlayerName() { return "t"; }
            @Override public void showResponse(String response) { }
            @Override public void showStreamChunk(String chunk, String currentMessage) { seen.append(chunk); }
            @Override public void handleError(String errorMessage) { }
            @Override public boolean isStreamOutputEnabled() { return true; }
        };
        String sse = "data: {\"choices\":[{\"delta\":{\"content\":\"hi\"}}]}\n\ndata: [DONE]\n\n";
        String result = parseSSE(mockResponse(sse), handler);
        assertEquals("hi", result);
        assertEquals("hi", seen.toString(), "流式回调应被调用");
    }

    @Test
    @DisplayName("extractCleanContent: 标准 AnalysisSummary 产出（不含规则文本）提取业务内容、排除统计噪音")
    void extractCleanContentStandardInputExcludesStatsNoise() throws Throwable {
        String prompt = "[用户输入]\n"
                + "查看一下我有几个家\n\n"
                + "[执行结果]\n"
                + "- [SUCCESS] 玩家有 2 个家: jia (world=local_hub), Home (world=local_hub)\n"
                + "\n"
                + "[统计] 成功: 1, 失败: 0, 跳过: 0";

        String result = extractCleanContent(prompt);

        // 用户输入保留；执行结果数据是噪音不进检索词（设计约束：检索词只来自玩家原始输入，
        // 执行结果为执行产物，含坐标/数量等动态数据，对静态知识库检索无增益且形态不可控）
        assertTrue(result.contains("查看一下我有几个家"), "应含用户输入: " + result);
        assertFalse(result.contains("玩家有 2 个家"), "执行结果数据不应进检索词: " + result);
        // 统计行与结构标记不应污染关键词提取
        assertFalse(result.contains("[统计]"), "不应含统计标记: " + result);
        assertFalse(result.contains("成功: 1"), "不应含统计计数: " + result);
        assertFalse(result.contains("[SUCCESS]"), "不应含状态标签: " + result);
    }

    @Test
    @DisplayName("extractCleanContent: 末尾追加规则文本（模拟 suffix 曾在 user 的旧场景）不影响提取结果")
    void extractCleanContentSuffixAppendedDoesNotChangeResult() throws Throwable {
        String base = "[用户输入]\n"
                + "查看一下我有几个家\n\n"
                + "[执行结果]\n"
                + "- [SUCCESS] 玩家有 2 个家: jia (world=local_hub), Home (world=local_hub)\n"
                + "\n"
                + "[统计] 成功: 1, 失败: 0, 跳过: 0";
        // 模拟 suffix 仍拼在 user 末尾的旧结构（[统计] 之后的规则文本）
        String withSuffix = base + "\n【最强禁令 - 绝对不可违反】\n禁止向玩家透露执行统计信息\n【回复要求】输出不超过400字";

        String resultBase = extractCleanContent(base);
        String resultWithSuffix = extractCleanContent(withSuffix);

        // [统计] 标记已截断 [执行结果] 段，suffix 规则文本不应进入提取结果
        assertEquals(resultBase, resultWithSuffix, "suffix 在 [统计] 之后，存与否提取结果应一致");
        assertFalse(resultWithSuffix.contains("最强禁令"), "不应含 suffix 规则文本: " + resultWithSuffix);
        assertFalse(resultWithSuffix.contains("回复要求"), "不应含 suffix 规则文本: " + resultWithSuffix);
    }

    /**
     * 反射调用 private extractCleanContent
     */
    private String extractCleanContent(String content) throws Throwable {
        Method m = GenericLLMProvider.class.getDeclaredMethod("extractCleanContent", String.class);
        m.setAccessible(true);
        try {
            return (String) m.invoke(provider, content);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    @Test
    @DisplayName("assembleUserContent: 空动态上下文不注入，原样返回 userMessage")
    void assembleUserContentNoDynamic() {
        String result = GenericLLMProvider.assembleUserContent("你好", null, null);
        assertEquals("你好", result, "无动态上下文时应原样返回 userMessage: " + result);
    }

    @Test
    @DisplayName("assembleUserContent: 知识库上下文注入，含「用户问题：」标签")
    void assembleUserContentWithKnowledge() {
        String result = GenericLLMProvider.assembleUserContent("钻石", "知识库片段内容", null);
        assertTrue(result.contains("知识库片段内容"), "应含知识库上下文: " + result);
        assertTrue(result.contains("用户问题："), "应含用户问题标签: " + result);
        assertTrue(result.endsWith("钻石"), "应以 userMessage 结尾: " + result);
    }

    @Test
    @DisplayName("assembleUserContent: 动态上下文注入在 userMessage 之前")
    void assembleUserContentWithDynamic() {
        String result = GenericLLMProvider.assembleUserContent("钻石", null, "【当前时间（系统自动注入）】2026年8月8日 12:00 CST");
        assertTrue(result.startsWith("【当前时间（系统自动注入）】"), "动态上下文应在最前: " + result);
        assertTrue(result.endsWith("钻石"), "应以 userMessage 结尾: " + result);
    }
}
