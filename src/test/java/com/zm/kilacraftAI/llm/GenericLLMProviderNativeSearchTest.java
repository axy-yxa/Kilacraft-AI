package com.zm.kilacraftAI.llm;

import com.google.gson.JsonObject;
import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.enums.CacheCallTypeEnum;
import com.zm.kilacraftAI.common.exception.EmptyResponseException;
import com.zm.kilacraftAI.config.ConfigManager;
import com.zm.kilacraftAI.handler.AIResponseHandler;
import com.zm.kilacraftAI.llm.CitationProcessor.Source;
import com.zm.kilacraftAI.service.mod.ModConnectionManager;
import com.zm.kilacraftAI.service.mod.PlayerOptionManager;
import com.zm.kilacraftAI.llm.GenericLLMProvider.BuiltRequest;
import com.zm.kilacraftAI.llm.cache.SSEParseResult;
import okhttp3.MediaType;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/**
 * 原生联网搜索在请求链路上的接线：请求体何时声明工具、流式响应如何解析、端点拒绝时如何判定。
 *
 * @author Zm_Mmm
 * @since 2026-12-16
 */
class GenericLLMProviderNativeSearchTest {

    private static final String URL = "https://api.deepseek.com/v1/chat/completions";
    private static final String MODEL = "deepseek-flash";
    private static final String TOOLS_JSON = "[{\"type\":\"deepseek_web_search\",\"name\":\"deepseek_web_search\"}]";

    private MockedStatic<KilacraftAI> pluginStatic;
    private ConfigManager configManager;
    private final DeepSeekServerTools serverTools = new DeepSeekServerTools();

    @BeforeEach
    void setUp() {
        KilacraftAI plugin = mock(KilacraftAI.class);
        when(plugin.getLogger()).thenReturn(Logger.getLogger("test"));
        configManager = mock(ConfigManager.class);
        when(plugin.getConfigManager()).thenReturn(configManager);
        pluginStatic = mockStatic(KilacraftAI.class);
        pluginStatic.when(KilacraftAI::getInstance).thenReturn(plugin);
    }

    @AfterEach
    void tearDown() {
        pluginStatic.close();
    }

    @Test
    @DisplayName("端点支持、玩家主动对话、非 JSON、处理器许可时，请求体声明 deepseek_web_search")
    void toolsAreAttachedForSupportedNormalChat() {
        seed(200);
        BuiltRequest built = provider(URL, MODEL).buildRequestBody("hi", null, null, "sys", null, false,
                CacheCallTypeEnum.NORMAL_CHAT, new RecordingHandler(true, false));

        assertTrue(built.nativeSearch());
        assertEquals(TOOLS_JSON, built.body().getAsJsonArray("tools").toString());
        assertFalse(built.body().has("tool_choice"));
        assertEquals(URL, built.apiUrl());
        assertEquals(MODEL, built.model());
    }

    @Test
    @DisplayName("其他调用类型、JSON 输出、处理器不许可，都不会带上工具")
    void toolsAreNotAttachedUnlessEveryConditionHolds() {
        seed(200);
        GenericLLMProvider provider = provider(URL, MODEL);
        AIResponseHandler allowing = new RecordingHandler(true, false);
        AIResponseHandler refusing = mock(AIResponseHandler.class);

        assertFalse(build(provider, CacheCallTypeEnum.SECONDARY_ANALYSIS, false, allowing).nativeSearch());
        assertFalse(build(provider, CacheCallTypeEnum.SUGGESTION, false, allowing).nativeSearch());
        assertFalse(build(provider, null, false, allowing).nativeSearch());
        assertFalse(build(provider, CacheCallTypeEnum.NORMAL_CHAT, true, allowing).nativeSearch());
        assertFalse(build(provider, CacheCallTypeEnum.NORMAL_CHAT, false, refusing).nativeSearch());
        assertFalse(build(provider, CacheCallTypeEnum.NORMAL_CHAT, false, null).nativeSearch());
    }

    @Test
    @DisplayName("端点不支持、状态未知、模型不是 DeepSeek 时，请求体与不带工具时完全一样")
    void toolsAreNotAttachedWithoutASupportedVerdict() {
        seed(400);
        GenericLLMProvider unsupported = provider(URL, MODEL);
        BuiltRequest built = build(unsupported, CacheCallTypeEnum.NORMAL_CHAT, false, new RecordingHandler(true, false));
        assertFalse(built.nativeSearch());
        assertEquals(Set.of("model", "temperature", "max_tokens", "stream", "stream_options", "thinking", "messages"),
                built.body().keySet());

        assertFalse(build(provider("", MODEL), CacheCallTypeEnum.NORMAL_CHAT, false, new RecordingHandler(true, false)).nativeSearch());
        assertFalse(build(provider(URL, "gpt-4o"), CacheCallTypeEnum.NORMAL_CHAT, false, new RecordingHandler(true, false)).nativeSearch());
    }

    @Test
    @DisplayName("真实请求被端点拒绝后，之后的请求不再声明工具")
    void rejectionByEndpointDisablesLaterRequests() {
        seed(200);
        GenericLLMProvider provider = provider(URL, MODEL);
        assertTrue(build(provider, CacheCallTypeEnum.NORMAL_CHAT, false, new RecordingHandler(true, false)).nativeSearch());

        serverTools.markUnsupported(URL, MODEL);
        provider.refreshConfigCache();
        assertFalse(build(provider, CacheCallTypeEnum.NORMAL_CHAT, false, new RecordingHandler(true, false)).nativeSearch());
    }

    @Test
    @DisplayName("只有 400 / 422 且错误体提到工具，才算端点拒绝服务端工具")
    void onlyToolRelatedClientErrorsCountAsRejection() {
        assertTrue(GenericLLMProvider.isServerToolRejected(400, "{\"error\":{\"message\":\"The server-side tool calls (deepseek_web_search, deepseek_read_url) are unavailable for model\"}}"));
        assertTrue(GenericLLMProvider.isServerToolRejected(422, "{\"detail\":\"tools[0].type: unknown variant `foo`\"}"));
        assertFalse(GenericLLMProvider.isServerToolRejected(400, "{\"error\":{\"message\":\"content policy violation\"}}"));
        assertFalse(GenericLLMProvider.isServerToolRejected(404, "{\"error\":{\"message\":\"tools not found\"}}"));
        assertFalse(GenericLLMProvider.isServerToolRejected(500, "tool upstream failed"));
        assertFalse(GenericLLMProvider.isServerToolRejected(400, null));
    }

    @Test
    @DisplayName("带工具的流式响应：上报工具活动，流式期间不露出标记，最终文本附来源")
    void nativeSearchStreamIsParsed() {
        RecordingHandler handler = new RecordingHandler(true, true);
        SSEParseResult result = provider(URL, MODEL).parseSSEStream(searchStream(), handler, null, null, true, false);

        assertEquals(List.of(true, false), handler.activities.stream().map(ToolActivity::started).toList());
        assertEquals("Minecraft 26.4", handler.activities.get(0).detail());

        assertEquals(List.of("根据报道", "根据报道，版本已发布。\n来源链接："), handler.visibleChunks);
        String expected = "根据报道，版本已发布。\n\n**来源**\n- [A](https://a.example/x)";
        assertEquals(expected, result.content());
        assertEquals(expected, handler.response);
        assertEquals(List.of(new Source("A", "https://a.example/x")), handler.sources.get(0));
        assertEquals(1, result.annotations().size());
        assertEquals(4003, result.usage().get("prompt_tokens").getAsInt());
    }

    @Test
    @DisplayName("不带工具的请求走原来的解析：正文原样返回，没有工具活动与来源")
    void plainStreamIsUntouched() {
        RecordingHandler handler = new RecordingHandler(true, true);
        SSEParseResult result = provider(URL, MODEL).parseSSEStream(searchStream(), handler, null, null, false, false);

        String raw = "根据报道[citationurl:1]，版本已发布。\n来源链接：[citationurl:1]";
        assertEquals(raw, result.content());
        assertEquals(raw, handler.response);
        assertTrue(handler.activities.isEmpty());
        assertTrue(handler.sources.isEmpty());
        assertEquals(List.of("根据报道[citation", raw), handler.visibleChunks);
    }

    @Test
    @DisplayName("标记清掉后只剩空白时按空响应处理")
    void blankAfterCleaningIsEmptyResponse() {
        String sse = "data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"来源链接：[citationurl:1]\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n";
        assertThrows(EmptyResponseException.class, () -> provider(URL, MODEL).parseSSEStream(sseResponse(sse), new RecordingHandler(true, false), null, null, true, false));
    }

    @Test
    @DisplayName("允许空结果的调用：模型输出空时不抛异常，原样返回空串")
    void emptyIsLegalWhenAllowed() {
        // 对话推荐的提示词要求模型「没有值得推荐的就输出空」，真机上 mimo-v2.6-flash 照做时返回了这样的流
        String sse = "data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"\",\"role\":\"assistant\"},\"finish_reason\":null}]}\n\n"
                + "data: {\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"stop\"}]}\n\n"
                + "data: [DONE]\n\n";
        RecordingHandler handler = new RecordingHandler(true, false);

        SSEParseResult result = provider(URL, MODEL).parseSSEStream(sseResponse(sse), handler, null, null, false, true);

        assertEquals("", result.content());
        assertEquals(List.of(), handler.visibleChunks, "空结果不向玩家输出任何片段");
    }

    @Test
    @DisplayName("不允许空结果的调用：同样的流仍抛空响应异常")
    void emptyStillFailsWhenNotAllowed() {
        String sse = "data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"\",\"role\":\"assistant\"},\"finish_reason\":null}]}\n\n"
                + "data: {\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"stop\"}]}\n\n"
                + "data: [DONE]\n\n";

        assertThrows(EmptyResponseException.class, () -> provider(URL, MODEL).parseSSEStream(sseResponse(sse), new RecordingHandler(true, false), null, null, false, false));
    }

    private void seed(int status) {
        serverTools.probeAsync(Runnable::run, (u, k, m) -> status, URL, "key", MODEL, false).join();
    }

    private GenericLLMProvider provider(String apiUrl, String model) {
        when(configManager.getLlmApiUrl()).thenReturn(apiUrl);
        when(configManager.getLlmModel()).thenReturn(model);
        when(configManager.getLlmApiKey()).thenReturn("key");
        return new GenericLLMProvider(serverTools);
    }

    private static BuiltRequest build(GenericLLMProvider provider, CacheCallTypeEnum callType, boolean json, AIResponseHandler handler) {
        return provider.buildRequestBody("hi", null, null, "sys", null, json, callType, handler);
    }

    /**
     * 一次联网搜索的流式响应：工具事件、夹带标记的正文、末分片里的引用与 usage
     */
    private static Response searchStream() {
        String sse = String.join("\n\n",
                "data: {\"id\":\"c1\",\"choices\":[{\"index\":0,\"delta\":{\"role\":\"assistant\",\"content\":\"\"},\"server_tool_event\":{\"type\":\"step_reasoning_done\",\"step\":0}}]}",
                "data: {\"id\":\"c1\",\"choices\":[{\"index\":0,\"delta\":{},\"server_tool_event\":{\"type\":\"call_started\",\"step\":0,\"call\":{\"index\":0,\"id\":\"srvtoolu_1\",\"type\":\"deepseek_web_search\",\"kind\":\"search\",\"action\":{\"type\":\"search\",\"queries\":[\"Minecraft 26.4\"]}}}}]}",
                "data: {\"id\":\"c1\",\"choices\":[{\"index\":0,\"delta\":{},\"server_tool_event\":{\"type\":\"call_completed\",\"step\":0,\"call\":{\"index\":0,\"id\":\"srvtoolu_1\",\"status\":\"completed\",\"sources\":[]}}}]}",
                "data: {\"id\":\"c1\",\"choices\":[{\"index\":0,\"delta\":{\"content\":\"根据报道[citation\"}}]}",
                "data: {\"id\":\"c1\",\"choices\":[{\"index\":0,\"delta\":{\"content\":\"url:1]，版本已发布。\\n来源链接：[citationurl:1]\"}}]}",
                "data: {\"id\":\"c1\",\"choices\":[{\"index\":0,\"delta\":{\"content\":\"\",\"annotations\":[{\"type\":\"url_citation\",\"url_citation\":{\"url\":\"https://a.example/x\",\"title\":\"A\",\"start_index\":0,\"end_index\":4}}]},\"finish_reason\":\"stop\"}]}",
                "data: {\"id\":\"c1\",\"choices\":[],\"usage\":{\"prompt_tokens\":4003,\"completion_tokens\":226,\"total_tokens\":4229}}",
                "data: [DONE]", "");
        return sseResponse(sse);
    }

    private static Response sseResponse(String body) {
        Request request = new Request.Builder().url(URL).build();
        return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(ResponseBody.create(body, MediaType.parse("text/event-stream"))).build();
    }

    /**
     * 记录回调的处理器
     */
    private static final class RecordingHandler implements AIResponseHandler {
        private final boolean allowTools;
        private final boolean stream;
        final List<ToolActivity> activities = new ArrayList<>();
        final List<String> visibleChunks = new ArrayList<>();
        final List<List<Source>> sources = new ArrayList<>();
        String response;

        RecordingHandler(boolean allowTools, boolean stream) {
            this.allowTools = allowTools;
            this.stream = stream;
        }

        @Override
        public UUID getPlayerId() {
            return UUID.randomUUID();
        }

        @Override
        public String getPlayerName() {
            return "tester";
        }

        @Override
        public void showResponse(String response) {
            this.response = response;
        }

        @Override
        public void showStreamChunk(String chunk, String currentMessage) {
            visibleChunks.add(currentMessage);
        }

        @Override
        public void handleError(String errorMessage) {
            fail("不应出现错误：" + errorMessage);
        }

        @Override
        public boolean isStreamOutputEnabled() {
            return stream;
        }

        @Override
        public boolean allowsServerTools() {
            return allowTools;
        }

        @Override
        public void showToolActivity(ToolActivity activity) {
            activities.add(activity);
        }

        @Override
        public void showSources(List<Source> sources) {
            this.sources.add(sources);
        }
    }

    @Test
    @DisplayName("带工具且开着深度思考时，max_tokens 抬到下限 2000；没开思考时仍是配置值")
    void maxTokensGetAFloorWhenToolsAndThinkingAreBothOn() {
        seed(200);
        when(configManager.getMaxTokens()).thenReturn(600);
        when(configManager.isDeepThinkingEnabled()).thenReturn(true);
        ModConnectionManager mod = mock(ModConnectionManager.class);
        PlayerOptionManager options = mock(PlayerOptionManager.class);
        org.bukkit.entity.Player player = mock(org.bukkit.entity.Player.class);
        java.util.UUID id = java.util.UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        when(KilacraftAI.getInstance().getModConnectionManager()).thenReturn(mod);
        when(KilacraftAI.getInstance().getPlayerOptionManager()).thenReturn(options);
        when(mod.isModReady(id)).thenReturn(true);
        when(options.isDeepThinkingEnabled(id)).thenReturn(true);
        RecordingHandler handler = new RecordingHandler(true, false);

        GenericLLMProvider provider = provider(URL, MODEL);
        BuiltRequest thinking = provider.buildRequestBody("hi", player, null, "sys", null, false, CacheCallTypeEnum.NORMAL_CHAT, handler);
        assertTrue(thinking.nativeSearch());
        assertEquals(2000, thinking.body().get("max_tokens").getAsInt(), "深度搜索的推理会挤占输出长度，要留出余地");

        when(options.isDeepThinkingEnabled(id)).thenReturn(false);
        BuiltRequest plain = provider.buildRequestBody("hi", player, null, "sys", null, false, CacheCallTypeEnum.NORMAL_CHAT, handler);
        assertEquals(600, plain.body().get("max_tokens").getAsInt());
    }
}
