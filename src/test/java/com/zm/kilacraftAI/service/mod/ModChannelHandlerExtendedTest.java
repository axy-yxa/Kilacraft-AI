package com.zm.kilacraftAI.service.mod;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.config.ConfigManager;
import com.zm.kilacraftAI.config.LanguageManager;
import com.zm.kilacraftAI.db.DatabaseManager;
import com.zm.kilacraftAI.db.service.ConversationPersistenceService;
import com.zm.kilacraftAI.service.conversation.ConversationManager;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * ModChannelHandler 扩展测试——命令执行/历史/新会话/STOP/清单下发/裁剪同步。
 *
 * @author Zm_Mmm
 * @since 2026-08-10
 */
class ModChannelHandlerExtendedTest {

    private KilacraftAI plugin;
    private Player player;
    private ModConnectionManager connectionManager;
    private PlayerOptionManager optionManager;
    private ModChannelHandler handler;
    private MockedStatic<KilacraftAI> staticMock;
    private UUID playerId;
    private ConfigManager configManager;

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
        configManager = mock(ConfigManager.class);
        when(plugin.getConfigManager()).thenReturn(configManager);
        when(plugin.getConversationManager()).thenReturn(mock(ConversationManager.class));
        when(plugin.getLanguageManager()).thenReturn(mock(LanguageManager.class));
        when(plugin.getLogger()).thenReturn(java.util.logging.Logger.getGlobal());
        when(plugin.getConfig()).thenReturn(mock(org.bukkit.configuration.file.FileConfiguration.class));

        handler = new ModChannelHandler(plugin, connectionManager, optionManager);
    }

    @AfterEach
    void tearDown() {
        staticMock.close();
    }

    /** 发送包并返回所有 S2C 回包（按 type 分组） */
    private java.util.List<JsonObject> sendAndCaptureAll(String type, JsonObject payload) {
        JsonObject env = ModProtocol.envelope(type, payload);
        handler.onPluginMessageReceived(ModProtocol.CHANNEL, player, ModProtocol.GSON.toJson(env).getBytes(StandardCharsets.UTF_8));
        ArgumentCaptor<byte[]> captor = ArgumentCaptor.forClass(byte[].class);
        verify(player, atLeastOnce()).sendPluginMessage(eq(plugin), eq(ModProtocol.CHANNEL), captor.capture());
        java.util.List<JsonObject> result = new java.util.ArrayList<>();
        for (byte[] b : captor.getAllValues()) {
            result.add(JsonParser.parseString(new String(b, StandardCharsets.UTF_8)).getAsJsonObject());
        }
        return result;
    }

    private JsonObject sendAndCapture(String type, JsonObject payload) {
        java.util.List<JsonObject> all = sendAndCaptureAll(type, payload);
        return all.get(all.size() - 1);
    }

    // ==================== 命令执行 ====================

    @Test
    @DisplayName("命令执行：plugins 被拦截（仅控制台）")
    void commandExecPluginsBlocked() {
        JsonObject req = new JsonObject();
        req.addProperty("command", "plugins");
        JsonObject rsp = sendAndCapture(ModProtocol.TYPE_COMMAND_EXEC, req);
        assertEquals(ModProtocol.TYPE_COMMAND_OUTPUT, rsp.get("type").getAsString());
        assertTrue(rsp.getAsJsonObject("payload").get("line").getAsString().contains("仅控制台"));
    }

    @Test
    @DisplayName("命令执行：空命令不处理（无任何回包）")
    void commandExecEmptyIgnored() {
        JsonObject req = new JsonObject();
        req.addProperty("command", "");
        JsonObject env = ModProtocol.envelope(ModProtocol.TYPE_COMMAND_EXEC, req);
        handler.onPluginMessageReceived(ModProtocol.CHANNEL, player, ModProtocol.GSON.toJson(env).getBytes(StandardCharsets.UTF_8));
        verify(player, never()).sendPluginMessage(eq(plugin), eq(ModProtocol.CHANNEL), any());
    }

    // ==================== 历史 ====================

    @Test
    @DisplayName("HISTORY_SYNC 带 timestamp 字段")
    void historySyncFields() {
        ConversationManager convManager = plugin.getConversationManager();
        java.util.Deque<ConversationManager.Message> history = new ArrayDeque<>();
        history.add(new ConversationManager.Message("user", "你好", 1000L));
        history.add(new ConversationManager.Message("assistant", "你好呀", 2000L));
        // handleOpenUi 走 getOrCreateHistory（内存注册 + 跨面板开合保持）
        when(convManager.getHistory(playerId)).thenReturn(history);

        JsonObject req = new JsonObject();
        JsonObject rsp = sendAndCapture(ModProtocol.TYPE_OPEN_UI, req);

        JsonObject payload = rsp.getAsJsonObject("payload");
        // OPEN_UI 会发多个包（HISTORY_SYNC/COMMAND_LIST/CONFIG_LIST/CONVERSATION_LIST），
        // 断言最后一个里一定有 messages——用 sendAndCaptureAll 找 HISTORY_SYNC
        java.util.List<JsonObject> all = sendAndCaptureAll(ModProtocol.TYPE_OPEN_UI, req);
        JsonObject sync = all.stream().filter(e -> ModProtocol.TYPE_HISTORY_SYNC.equals(e.get("type").getAsString()))
                .findFirst().orElseThrow();
        JsonObject syncPayload = sync.getAsJsonObject("payload");
        assertTrue(syncPayload.has("messages"));
        assertEquals(2, syncPayload.getAsJsonArray("messages").size());
        JsonObject first = syncPayload.getAsJsonArray("messages").get(0).getAsJsonObject();
        assertTrue(first.has("timestamp"), "消息应带 timestamp");
        assertEquals(1000L, first.get("timestamp").getAsLong());
    }

    @Test
    @DisplayName("HISTORY_LOAD_MORE：非本人会话被归属校验拒绝（数据隔离红线）")
    void historyLoadMoreRejectsForeignSession() throws java.sql.SQLException {
        ConversationPersistenceService persistence = mock(ConversationPersistenceService.class);
        when(plugin.getPersistenceService()).thenReturn(persistence);
        when(persistence.isSessionOwnedBy(99L, playerId)).thenReturn(false);

        JsonObject req = new JsonObject();
        req.addProperty("sessionId", 99L);
        req.addProperty("beforeTimestamp", System.currentTimeMillis());
        handler.onPluginMessageReceived(ModProtocol.CHANNEL, player,
                ModProtocol.GSON.toJson(ModProtocol.envelope(ModProtocol.TYPE_HISTORY_LOAD_MORE, req)).getBytes(StandardCharsets.UTF_8));

        verify(persistence, timeout(1000)).isSessionOwnedBy(99L, playerId);
        verify(persistence, after(200).never()).loadOlderSessionMessages(anyLong(), anyLong(), anyInt());
        verify(player, never()).sendPluginMessage(eq(plugin), eq(ModProtocol.CHANNEL), any());
    }

    @Test
    @DisplayName("HISTORY_LOAD_MORE：本人会话正常加载更早历史")
    void historyLoadMoreOwnSessionLoads() throws java.sql.SQLException {
        ConversationPersistenceService persistence = mock(ConversationPersistenceService.class);
        when(plugin.getPersistenceService()).thenReturn(persistence);
        when(persistence.isSessionOwnedBy(5L, playerId)).thenReturn(true);
        java.util.Deque<ConversationManager.Message> older = new ArrayDeque<>();
        older.add(new ConversationManager.Message("user", "旧消息", 500L));
        when(persistence.loadOlderSessionMessages(eq(5L), anyLong(), anyInt())).thenReturn(older);

        JsonObject req = new JsonObject();
        req.addProperty("sessionId", 5L);
        req.addProperty("beforeTimestamp", System.currentTimeMillis());
        handler.onPluginMessageReceived(ModProtocol.CHANNEL, player,
                ModProtocol.GSON.toJson(ModProtocol.envelope(ModProtocol.TYPE_HISTORY_LOAD_MORE, req)).getBytes(StandardCharsets.UTF_8));

        // 异步任务：先等 DB 加载发生，再捕获回包（回包在 DB 调用之后发出）
        verify(persistence, timeout(1000)).loadOlderSessionMessages(eq(5L), anyLong(), anyInt());
        ArgumentCaptor<byte[]> captor = ArgumentCaptor.forClass(byte[].class);
        verify(player, timeout(1000).atLeastOnce()).sendPluginMessage(eq(plugin), eq(ModProtocol.CHANNEL), captor.capture());
        JsonObject rsp = JsonParser.parseString(new String(captor.getValue(), StandardCharsets.UTF_8)).getAsJsonObject();

        assertEquals(ModProtocol.TYPE_HISTORY_SYNC, rsp.get("type").getAsString());
        JsonObject payload = rsp.getAsJsonObject("payload");
        assertEquals(5L, payload.get("sessionId").getAsLong());
        assertEquals(1, payload.getAsJsonArray("messages").size());
    }

    // ==================== 新会话 ====================

    @Test
    @DisplayName("新会话：视图重置 + 经完成回调回空 HISTORY_SYNC")
    void newConversationClearsHistory() {
        ConversationManager convManager = plugin.getConversationManager();
        // 模拟视图链回调执行（真实实现经链异步）：空 sync 在 reset 落地后发出
        doAnswer(inv -> {
            inv.<Runnable>getArgument(1).run();
            return null;
        }).when(convManager).resetToNewSession(any(), any(Runnable.class));
        JsonObject req = new JsonObject();
        JsonObject rsp = sendAndCapture(ModProtocol.TYPE_NEW_CONVERSATION, req);
        assertEquals(ModProtocol.TYPE_HISTORY_SYNC, rsp.get("type").getAsString());
        verify(convManager).resetToNewSession(eq(playerId), any(Runnable.class));
        assertEquals(0, rsp.getAsJsonObject("payload").getAsJsonArray("messages").size());
    }

    @Test
    @DisplayName("新会话：无权限门禁——开新会话是基础能力（重置视图 + clear:true 空 sync）")
    void newConversationNoPermissionGate() {
        ConversationManager convManager = plugin.getConversationManager();
        doAnswer(inv -> {
            inv.<Runnable>getArgument(1).run();
            return null;
        }).when(convManager).resetToNewSession(any(), any(Runnable.class));
        JsonObject req = new JsonObject();
        JsonObject rsp = sendAndCapture(ModProtocol.TYPE_NEW_CONVERSATION, req);
        assertEquals(ModProtocol.TYPE_HISTORY_SYNC, rsp.get("type").getAsString());
        assertTrue(rsp.getAsJsonObject("payload").has("clear"), "空同步必须带 clear 标记（客户端免疫层依赖）");
        verify(convManager).resetToNewSession(eq(playerId), any(Runnable.class));
    }

    // ==================== 选项同步 ====================

    @Test
    @DisplayName("OPTION_UPDATE：webSearch 与 deepThinking 都写入 per-player 状态")
    void optionUpdateBoth() {
        JsonObject req = new JsonObject();
        req.addProperty("webSearch", true);
        req.addProperty("deepThinking", true);
        JsonObject env = ModProtocol.envelope(ModProtocol.TYPE_OPTION_UPDATE, req);
        handler.onPluginMessageReceived(ModProtocol.CHANNEL, player, ModProtocol.GSON.toJson(env).getBytes(StandardCharsets.UTF_8));
        assertTrue(optionManager.isWebSearchEnabled(playerId));
        assertTrue(optionManager.isDeepThinkingEnabled(playerId));
        // OPTION_UPDATE 是纯 C2S 同步，服务端无回包
        verify(player, never()).sendPluginMessage(eq(plugin), eq(ModProtocol.CHANNEL), any());
    }

    // ==================== 清理 ====================

    @Test
    @DisplayName("cleanupPlayer：统一生命周期清理")
    void cleanupPlayerClearsState() {
        var rlm = com.zm.kilacraftAI.service.lifecycle.RequestLifecycleManager.getInstance();
        var gen = rlm.tryBegin(playerId, 1L);
        assertTrue(gen.isPresent(), "tryBegin 应成功");

        handler.cleanupPlayer(playerId);
        assertFalse(rlm.isCancelled(playerId, 1L, gen.getAsLong()), "退服后旧世代不再有效");
    }

    @Test
    @DisplayName("cleanup：onDisable 清空全部状态")
    void cleanupClearsAll() {
        var rlm = com.zm.kilacraftAI.service.lifecycle.RequestLifecycleManager.getInstance();
        assertTrue(rlm.tryBegin(playerId, 1L).isPresent());

        handler.cleanup();
        assertTrue(rlm.tryBegin(playerId, 1L).isPresent(), "cleanup 后可再次 tryBegin");
    }

    // ==================== 清单下发 ====================

    @Test
    @DisplayName("sendCommandList：按权限过滤（无权限命令不进清单）")
    void commandListPermissionFiltered() {
        LanguageManager lm = plugin.getLanguageManager();
        when(lm.getHelpReload()).thenReturn("/kila reload");
        when(lm.getHelpSkills()).thenReturn("/kila skills");
        when(player.hasPermission("kilacraft.reload")).thenReturn(true);
        when(player.hasPermission("kilacraft.query.self")).thenReturn(false);

        handler.sendCommandList(player);
        ArgumentCaptor<byte[]> captor = ArgumentCaptor.forClass(byte[].class);
        verify(player, atLeastOnce()).sendPluginMessage(eq(plugin), eq(ModProtocol.CHANNEL), captor.capture());
        byte[] last = captor.getAllValues().get(captor.getAllValues().size() - 1);
        JsonObject env = JsonParser.parseString(new String(last, StandardCharsets.UTF_8)).getAsJsonObject();
        assertEquals(ModProtocol.TYPE_COMMAND_LIST, env.get("type").getAsString());
        JsonObject payload = env.getAsJsonObject("payload");
        // reload 有权限（在清单），history 无权限（不在清单）
        boolean hasReload = false, hasHistory = false;
        for (var e : payload.getAsJsonArray("commands")) {
            String name = e.getAsJsonObject().get("name").getAsString();
            if ("reload".equals(name)) hasReload = true;
            if ("history".equals(name)) hasHistory = true;
        }
        assertTrue(hasReload, "有权限的 reload 应在清单");
        assertFalse(hasHistory, "无权限的 history 不应在清单");
    }

    @Test
    @DisplayName("sendConfigList：非管理员不收到配置清单")
    void configListAdminOnly() {
        when(player.hasPermission("kilacraft.reload")).thenReturn(false);
        handler.sendConfigList(player);
        verify(player, never()).sendPluginMessage(eq(plugin), eq(ModProtocol.CHANNEL), any());
    }

}
