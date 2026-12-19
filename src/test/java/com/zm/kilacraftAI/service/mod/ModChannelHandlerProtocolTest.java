package com.zm.kilacraftAI.service.mod;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.enums.ConversationSourceEnum;
import com.zm.kilacraftAI.common.enums.OutputScenarioEnum;
import com.zm.kilacraftAI.common.enums.PluginPermissionEnum;
import com.zm.kilacraftAI.config.ConfigManager;
import com.zm.kilacraftAI.config.LanguageManager;
import com.zm.kilacraftAI.db.DatabaseManager;
import com.zm.kilacraftAI.handler.AIRequestHandler;
import com.zm.kilacraftAI.llm.LLMManager;
import com.zm.kilacraftAI.service.conversation.ConversationManager;
import com.zm.kilacraftAI.service.suggestion.SuggestionManager;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * ModChannelHandler 协议入站处理测试——分享/配置/推荐/在途互斥的 payload 断言。
 *
 * <p>捕获 {@code player.sendPluginMessage} 的 payload，反序列化为 JSON 信封后断言
 * type/reason/status 字段。这是手工进游戏验证最费时的部分。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-10
 */
class ModChannelHandlerProtocolTest {

    private KilacraftAI plugin;
    private Player player;
    private ModConnectionManager connectionManager;
    private PlayerOptionManager optionManager;
    private ModChannelHandler handler;
    private MockedStatic<KilacraftAI> staticMock;
    private UUID playerId;

    @BeforeEach
    void setUp() {
        staticMock = Mockito.mockStatic(KilacraftAI.class);
        plugin = mock(KilacraftAI.class);
        when(KilacraftAI.getInstance()).thenReturn(plugin);
        playerId = UUID.randomUUID();
        player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(playerId);
        when(player.getName()).thenReturn("TestPlayer");
        when(player.isOnline()).thenReturn(true);

        connectionManager = mock(ModConnectionManager.class);
        when(connectionManager.isModReady(playerId)).thenReturn(true);
        optionManager = new PlayerOptionManager();
        when(plugin.getConfigManager()).thenReturn(mock(ConfigManager.class));
        when(plugin.getConversationManager()).thenReturn(mock(ConversationManager.class));
        when(plugin.getLanguageManager()).thenReturn(mock(LanguageManager.class));
        when(plugin.getDatabaseManager()).thenReturn(null);
        when(plugin.getLogger()).thenReturn(java.util.logging.Logger.getGlobal());
        when(plugin.getConfig()).thenReturn(org.mockito.Mockito.mock(org.bukkit.configuration.file.FileConfiguration.class));

        handler = new ModChannelHandler(plugin, connectionManager, optionManager);
    }

    @AfterEach
    void tearDown() {
        staticMock.close();
    }

    // ==================== 工具 ====================

    /**
     * 发送一个 C2S 包，捕获服务端回包。
     */
    private JsonObject sendAndCapture(String type, JsonObject payload) {
        return sendAndCapture(type, payload, null);
    }

    /**
     * 发送 C2S 包，捕获指定 type 的回包（服务端可能补发多个包，如 CONFIG_UPDATE 成功后补发 CONFIG_LIST）。
     */
    private JsonObject sendAndCapture(String type, JsonObject payload, String expectRspType) {
        JsonObject env = ModProtocol.envelope(type, payload);
        handler.onPluginMessageReceived(ModProtocol.CHANNEL, player, ModProtocol.GSON.toJson(env).getBytes(StandardCharsets.UTF_8));
        ArgumentCaptor<byte[]> captor = ArgumentCaptor.forClass(byte[].class);
        verify(player, atLeastOnce()).sendPluginMessage(eq(plugin), eq(ModProtocol.CHANNEL), captor.capture());
        // 取最后一个匹配 type 的回包（无过滤时取最后一个）
        java.util.List<byte[]> all = captor.getAllValues();
        for (int i = all.size() - 1; i >= 0; i--) {
            JsonObject rsp = JsonParser.parseString(new String(all.get(i), StandardCharsets.UTF_8)).getAsJsonObject();
            if (expectRspType == null || expectRspType.equals(rsp.get("type").getAsString())) {
                return rsp;
            }
        }
        return JsonParser.parseString(new String(all.get(all.size() - 1), StandardCharsets.UTF_8)).getAsJsonObject();
    }

    private String payloadField(JsonObject envelope, String field) {
        return envelope.getAsJsonObject("payload").get(field).getAsString();
    }

    private JsonObject userInput(String text) {
        JsonObject payload = new JsonObject();
        payload.addProperty("text", text);
        return payload;
    }

    // ==================== 分享（SHARE_REQUEST） ====================

    @Test
    @DisplayName("分享开关关闭 → SHARE_RESULT disabled")
    void shareDisabled() {
        when(plugin.getConfigManager().isShareEnabled()).thenReturn(false);
        JsonObject req = new JsonObject();
        req.add("messages", new com.google.gson.JsonArray());
        JsonObject rsp = sendAndCapture(ModProtocol.TYPE_SHARE_REQUEST, req);
        assertEquals(ModProtocol.TYPE_SHARE_RESULT, rsp.get("type").getAsString());
        assertEquals("disabled", payloadField(rsp, "reason"));
    }

    @Test
    @DisplayName("分享无权限 → SHARE_RESULT no_permission")
    void shareNoPermission() {
        when(plugin.getConfigManager().isShareEnabled()).thenReturn(true);
        when(player.hasPermission("kilacraft.share")).thenReturn(false);
        JsonObject req = new JsonObject();
        req.add("messages", new com.google.gson.JsonArray());
        JsonObject rsp = sendAndCapture(ModProtocol.TYPE_SHARE_REQUEST, req);
        assertEquals("no_permission", payloadField(rsp, "reason"));
    }

    @Test
    @DisplayName("分享空消息列表 → SHARE_RESULT empty")
    void shareEmpty() {
        when(plugin.getConfigManager().isShareEnabled()).thenReturn(true);
        when(player.hasPermission("kilacraft.share")).thenReturn(true);
        JsonObject req = new JsonObject();
        req.add("messages", new com.google.gson.JsonArray());
        JsonObject rsp = sendAndCapture(ModProtocol.TYPE_SHARE_REQUEST, req);
        assertEquals("empty", payloadField(rsp, "reason"));
    }

    @Test
    @DisplayName("分享畸形 messages（非数组）→ 不崩溃且返回 failed")
    void shareMalformedPayload() {
        when(plugin.getConfigManager().isShareEnabled()).thenReturn(true);
        when(player.hasPermission("kilacraft.share")).thenReturn(true);
        JsonObject req = new JsonObject();
        req.add("messages", new com.google.gson.JsonPrimitive("not-an-array"));
        JsonObject rsp = sendAndCapture(ModProtocol.TYPE_SHARE_REQUEST, req);
        assertEquals(ModProtocol.TYPE_SHARE_RESULT, rsp.get("type").getAsString());
        assertEquals("failed", payloadField(rsp, "reason"));
    }

    @Test
    @DisplayName("分享超长内容 → SHARE_RESULT too_long")
    void shareTooLong() {
        when(plugin.getConfigManager().isShareEnabled()).thenReturn(true);
        when(player.hasPermission("kilacraft.share")).thenReturn(true);
        JsonObject req = new JsonObject();
        com.google.gson.JsonArray arr = new com.google.gson.JsonArray();
        for (int i = 0; i < 200; i++) {
            JsonObject m = new JsonObject();
            m.addProperty("role", "user");
            m.addProperty("content", "很长很长的内容".repeat(20));
            arr.add(m);
        }
        req.add("messages", arr);
        JsonObject rsp = sendAndCapture(ModProtocol.TYPE_SHARE_REQUEST, req);
        assertEquals("too_long", payloadField(rsp, "reason"));
    }

    // ==================== 配置（CONFIG_UPDATE） ====================

    @Test
    @DisplayName("配置更新无权限 → CONFIG_RESULT no_permission")
    void configNoPermission() {
        when(player.hasPermission("kilacraft.reload")).thenReturn(false);
        JsonObject req = new JsonObject();
        req.addProperty("key", "public_reply");
        req.addProperty("value", "true");
        JsonObject rsp = sendAndCapture(ModProtocol.TYPE_CONFIG_UPDATE, req);
        assertEquals(ModProtocol.TYPE_CONFIG_RESULT, rsp.get("type").getAsString());
        assertEquals("no_permission", payloadField(rsp, "reason"));
    }

    @Test
    @DisplayName("配置更新未知 key → CONFIG_RESULT unknown_key")
    void configUnknownKey() {
        when(player.hasPermission("kilacraft.reload")).thenReturn(true);
        JsonObject req = new JsonObject();
        req.addProperty("key", "not_exists");
        req.addProperty("value", "true");
        JsonObject rsp = sendAndCapture(ModProtocol.TYPE_CONFIG_UPDATE, req);
        assertEquals("unknown_key", payloadField(rsp, "reason"));
    }

    @Test
    @DisplayName("配置更新非法布尔 → CONFIG_RESULT invalid_boolean")
    void configInvalidBoolean() {
        when(player.hasPermission("kilacraft.reload")).thenReturn(true);
        JsonObject req = new JsonObject();
        req.addProperty("key", "public_reply");
        req.addProperty("value", "yes");
        JsonObject rsp = sendAndCapture(ModProtocol.TYPE_CONFIG_UPDATE, req);
        assertEquals("invalid_boolean", payloadField(rsp, "reason"));
    }

    @Test
    @DisplayName("配置更新越界数字 → CONFIG_RESULT out_of_range")
    void configOutOfRange() {
        when(player.hasPermission("kilacraft.reload")).thenReturn(true);
        JsonObject req = new JsonObject();
        req.addProperty("key", "cooldown_seconds");
        req.addProperty("value", "99999");
        JsonObject rsp = sendAndCapture(ModProtocol.TYPE_CONFIG_UPDATE, req);
        assertEquals("out_of_range", payloadField(rsp, "reason"));
    }

    @Test
    @DisplayName("配置更新成功 → CONFIG_RESULT ok（且补发 CONFIG_LIST 刷新）")
    void configOk() {
        when(player.hasPermission("kilacraft.reload")).thenReturn(true);
        JsonObject req = new JsonObject();
        req.addProperty("key", "public_reply");
        req.addProperty("value", "true");
        JsonObject rsp = sendAndCapture(ModProtocol.TYPE_CONFIG_UPDATE, req, ModProtocol.TYPE_CONFIG_RESULT);
        assertEquals("ok", payloadField(rsp, "reason"));
        assertEquals(true, rsp.getAsJsonObject("payload").get("success").getAsBoolean());
        // 成功后应补发 CONFIG_LIST（客户端刷新显示新值）
        JsonObject listRsp = sendAndCapture(ModProtocol.TYPE_CONFIG_UPDATE, req, ModProtocol.TYPE_CONFIG_LIST);
        assertEquals(ModProtocol.TYPE_CONFIG_LIST, listRsp.get("type").getAsString());
    }

    // ==================== 推荐点击保留开关（审查回归） ====================

    @Test
    @DisplayName("推荐点击保留深度思考开关（不静默重置为 false）")
    void selectRecommendPreservesDeepThinking() throws Exception {
        // 玩家开启深度思考
        optionManager.setDeepThinking(playerId, true);
        // mock 冷却就绪 + 历史
        AIRequestHandler modHandler = mock(AIRequestHandler.class);
        when(modHandler.isCooldownReady(playerId)).thenReturn(true);
        // 用反射替换 handler 私有字段
        java.lang.reflect.Field f = ModChannelHandler.class.getDeclaredField("modRequestHandler");
        f.setAccessible(true);
        f.set(handler, modHandler);
        com.zm.kilacraftAI.service.conversation.ConversationManager convMock = plugin.getConversationManager();
        doAnswer(inv -> {
                    java.util.function.Consumer<com.zm.kilacraftAI.service.conversation.ConversationManager.SessionRef> cb = inv.getArgument(3);
                    cb.accept(new com.zm.kilacraftAI.service.conversation.ConversationManager.SessionRef(1L, new java.util.ArrayDeque<>()));
                    return null;
                }).when(convMock).resolveSession(eq(playerId), any(), any(), any());

        // 发 SELECT_RECOMMEND
        JsonObject payload = new JsonObject();
        payload.addProperty("question", "推荐的问题");
        sendAndCapture(ModProtocol.TYPE_SELECT_RECOMMEND, payload);

        // 关键断言：handleUserInput 不会把 deepThinking 重置为 false
        assertTrue(optionManager.isDeepThinkingEnabled(playerId),
                "推荐点击不应静默关闭深度思考开关（审查修复回归）");
    }

    // ==================== 在途互斥（审查回归） ====================

    @Test
    @DisplayName("冷却拒绝路径不触碰统一生命周期在途标记")
    void cooldownRejectDoesNotClearInflight() throws Exception {
        var rlm = com.zm.kilacraftAI.service.lifecycle.RequestLifecycleManager.getInstance();
        rlm.clearAll();
        var gen = rlm.tryBegin(playerId, 1L);
        assertTrue(gen.isPresent(), "先构造在途状态");

        AIRequestHandler modHandler = mock(AIRequestHandler.class);
        when(modHandler.isCooldownReady(playerId)).thenReturn(false);
        when(modHandler.getRemainingCooldownSeconds(playerId)).thenReturn(5L);
        java.lang.reflect.Field hf = ModChannelHandler.class.getDeclaredField("modRequestHandler");
        hf.setAccessible(true);
        hf.set(handler, modHandler);

        sendAndCapture(ModProtocol.TYPE_USER_INPUT, userInput("你好"));

        assertFalse(rlm.tryBegin(playerId, 1L).isPresent(), "冷却拒绝不应清除在途标记");
        rlm.end(playerId, 1L, gen.getAsLong());
    }

    @Test
    @DisplayName("STREAM_END：带来源时附带 sources 数组（title + url），没有来源时不带该字段")
    void streamEndCarriesSources() {
        handler.sendStreamMessage(player, "正文\n\n**来源**\n- [A](https://a.example/x)", OutputScenarioEnum.NORMAL_CHAT, 7L,
                java.util.List.of(new com.zm.kilacraftAI.llm.CitationProcessor.Source("A", "https://a.example/x")));
        JsonObject withSources = lastSentEnvelope();
        assertEquals("STREAM_END", withSources.get("type").getAsString());
        JsonObject payload = withSources.getAsJsonObject("payload");
        com.google.gson.JsonArray sources = payload.getAsJsonArray("sources");
        assertEquals(1, sources.size());
        assertEquals("A", sources.get(0).getAsJsonObject().get("title").getAsString());
        assertEquals("https://a.example/x", sources.get(0).getAsJsonObject().get("url").getAsString());

        handler.sendStreamMessage(player, "普通回复", OutputScenarioEnum.NORMAL_CHAT, 7L);
        assertFalse(lastSentEnvelope().getAsJsonObject("payload").has("sources"));
    }

    private JsonObject lastSentEnvelope() {
        ArgumentCaptor<byte[]> captor = ArgumentCaptor.forClass(byte[].class);
        verify(player, atLeastOnce()).sendPluginMessage(eq(plugin), eq(ModProtocol.CHANNEL), captor.capture());
        java.util.List<byte[]> all = captor.getAllValues();
        return JsonParser.parseString(new String(all.get(all.size() - 1), StandardCharsets.UTF_8)).getAsJsonObject();
    }
}
