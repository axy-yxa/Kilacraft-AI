package com.zm.kilacraftAI.service.mod;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.command.TabCompleter;
import com.zm.kilacraftAI.common.enums.ConversationSourceEnum;
import com.zm.kilacraftAI.common.enums.OutputScenarioEnum;
import com.zm.kilacraftAI.common.enums.PluginPermissionEnum;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.compat.folia.FoliaCompat;
import com.zm.kilacraftAI.db.dao.ConversationDao;
import com.zm.kilacraftAI.db.service.ConversationPersistenceService;
import com.zm.kilacraftAI.handler.AIRequestHandler;
import com.zm.kilacraftAI.i18n.I18nService;
import com.zm.kilacraftAI.llm.GenericLLMProvider;
import com.zm.kilacraftAI.service.announcement.AnnouncementMessage;
import com.zm.kilacraftAI.service.conversation.ConversationManager;
import com.zm.kilacraftAI.service.lifecycle.RequestLifecycleManager;
import com.zm.kilacraftAI.service.share.ShareBookService;
import com.zm.kilacraftAI.skills.framework.lifecycle.LifecycleHookRegistry;
import com.zm.kilacraftAI.skills.framework.resume.PendingResume;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.messaging.PluginMessageListener;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/**
 * 客户端 Mod 通道处理器。
 *
 * <p>负责 {@link ModProtocol#CHANNEL} 的注册、出站序列化与分片、入站解析与路由。
 * 入站按 {@code type} 分发：握手确认、玩家输入注入、推荐点击、NEED_INFO 补全、UI 生命周期。</p>
 * <p>出站统一经 {@link #send}，payload 超 {@link ModProtocol#CHUNK_THRESHOLD} 自动拆 CHUNK 包。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-09
 */
public class ModChannelHandler implements PluginMessageListener {

    private final KilacraftAI plugin;
    private final ModConnectionManager connectionManager;
    private final PlayerOptionManager optionManager;

    /**
     * Mod 输入专用请求处理器（独立实例，冷却与聊天/命令各自独立）
     */
    private final AIRequestHandler modRequestHandler;

    /**
     * 管理员配置面板的白名单配置项注册表（CONFIG_LIST/UPDATE 用）
     */
    private final ModConfigRegistry configRegistry;

    /**
     * 生命周期钩子消费者（事件 → 协议包统一转发）
     */
    private ModLifecycleListener lifecycleListener;

    public ModChannelHandler(KilacraftAI plugin, ModConnectionManager connectionManager, PlayerOptionManager optionManager) {
        this.plugin = plugin;
        this.connectionManager = connectionManager;
        this.optionManager = optionManager;
        this.modRequestHandler = new AIRequestHandler(plugin);
        this.configRegistry = new ModConfigRegistry(plugin);
    }

    /**
     * 注册通道（onEnable 调用）。
     */
    public void register() {
        plugin.getServer().getMessenger().registerOutgoingPluginChannel(plugin, ModProtocol.CHANNEL);
        plugin.getServer().getMessenger().registerIncomingPluginChannel(plugin, ModProtocol.CHANNEL, this);
        // 注册生命周期钩子消费者（事件 → 协议包统一转发）
        lifecycleListener = new ModLifecycleListener(plugin);
        var registry = LifecycleHookRegistry.getInstance();
        registry.registerRequestHook(lifecycleListener);
        registry.registerLlmHook(lifecycleListener);
        registry.registerSkillHook(lifecycleListener);
        PluginLoggerUtil.info("Mod通道", "已注册插件消息通道 {}", ModProtocol.CHANNEL);
    }

    /**
     * 发送完整信封给玩家（自动分片）。
     */
    public void send(Player player, JsonObject envelope) {
        if (player == null || !player.isOnline()) return;
        if (!connectionManager.isModReady(player.getUniqueId())) return;

        byte[] data = ModProtocol.GSON.toJson(envelope).getBytes(StandardCharsets.UTF_8);
        if (data.length <= ModProtocol.CHUNK_THRESHOLD) {
            player.sendPluginMessage(plugin, ModProtocol.CHANNEL, data);
            return;
        }
        sendChunked(player, envelope.get("type").getAsString(), data);
    }

    /**
     * 发送 HELLO 握手包（进服时主动发，玩家未装 Mod 则被忽略）。
     */
    public void sendHello(Player player) {
        ModConnectionManager.Capabilities caps = connectionManager.capabilities();
        JsonObject payload = new JsonObject();
        payload.addProperty("protoVersion", ModProtocol.PROTO_VERSION);
        payload.addProperty("minProtoVersion", ModProtocol.MIN_PROTO_VERSION);
        payload.add("capabilities", ModProtocol.helloCapabilities(caps.webSearch(), caps.deepThinking(), caps.shareEnabled()));
        // 管理员标志（仅 UI 展示——控制侧边栏管理员区块显隐；安全边界在各 handler 的现场权限校验，不信客户端）
        payload.addProperty("isAdmin", PluginPermissionEnum.RELOAD.hasPermission(player));
        JsonObject env = ModProtocol.envelope(ModProtocol.TYPE_HELLO, payload);
        byte[] data = ModProtocol.GSON.toJson(env).getBytes(StandardCharsets.UTF_8);
        if (player.isOnline()) {
            player.sendPluginMessage(plugin, ModProtocol.CHANNEL, data);
        }
    }

    /**
     * 重发 HELLO 给所有在线且握手就绪的 Mod 玩家（reload 后能力位刷新用）。
     */
    public void resendHelloToAllReady() {
        for (UUID pid : connectionManager.getReadyPlayerIds()) {
            org.bukkit.entity.Player p = plugin.getServer().getPlayer(pid);
            if (p != null && p.isOnline()) {
                sendHello(p);
            }
        }
    }

    /**
     * 发送非流式完整 AI 回复（原始 Markdown）。
     */
    public void sendStreamMessage(Player player, String rawMarkdown, OutputScenarioEnum scenario) {
        JsonObject payload = new JsonObject();
        payload.addProperty("replyId", player.getUniqueId().toString());
        payload.addProperty("content", rawMarkdown);
        payload.addProperty("scenario", ModProtocol.scenarioTag(scenario));
        // 带本轮 token 用量（供 Mod 端 token 标注；consumeLastTokens 一次性读取，-1 时客户端不显示）
        int totalTokens = -1;
        if (plugin.getLlmManager() != null && plugin.getLlmManager().getCurrentProvider() instanceof GenericLLMProvider generic) {
            totalTokens = generic.consumeLastTotalTokens(player.getUniqueId());
        }
        payload.addProperty("totalTokens", totalTokens);
        send(player, ModProtocol.envelope(ModProtocol.TYPE_STREAM_END, payload));
    }

    /**
     * 发送流式增量 chunk（原始 Markdown 增量）。
     */
    public void sendStreamChunk(Player player, String delta) {
        JsonObject payload = new JsonObject();
        payload.addProperty("replyId", player.getUniqueId().toString());
        payload.addProperty("delta", delta);
        send(player, ModProtocol.envelope(ModProtocol.TYPE_STREAM_CHUNK, payload));
    }

    /**
     * 发送流式开始包（携带输出场景，供客户端渲染载体）。
     */
    public void sendStreamStart(Player player, OutputScenarioEnum scenario) {
        JsonObject payload = new JsonObject();
        payload.addProperty("replyId", player.getUniqueId().toString());
        payload.addProperty("scenario", ModProtocol.scenarioTag(scenario));
        send(player, ModProtocol.envelope(ModProtocol.TYPE_STREAM_START, payload));
    }

    /**
     * 发送流式取消包（reason 为取消原因，如 stopped）。
     */
    public void sendStreamCancel(Player player, String reason) {
        JsonObject payload = new JsonObject();
        payload.addProperty("replyId", player.getUniqueId().toString());
        payload.addProperty("reason", reason != null ? reason : "");
        send(player, ModProtocol.envelope(ModProtocol.TYPE_STREAM_CANCEL, payload));
    }

    /**
     * STOP_GENERATION：玩家主动停止当前生成。统一生命周期取消（置位取消世代 + 释放互斥 + 中断在途 LLM 调用）。
     * STREAM_CANCEL 由 ModLifecycleListener.onCancel 钩子消费者响应发出。
     * 取消后该世代请求的所有链上阶段短路（技能执行/后续 LLM 调用/输出/写历史）。
     */
    public void handleStopGeneration(Player player) {
        RequestLifecycleManager.getInstance().cancel(player.getUniqueId());
    }

    /**
     * 错误（遵守 §c 协议，message 已含 §c 前缀）。运行期失败走此路径。
     */
    public void sendError(Player player, String errorMessage) {
        sendErrorRaw(player, errorMessage);
    }

    /**
     * 只发 ERROR 包——供运行期错误路径（sendError）使用。
     */
    private void sendErrorRaw(Player player, String errorMessage) {
        JsonObject payload = new JsonObject();
        payload.addProperty("message", errorMessage);
        send(player, ModProtocol.envelope(ModProtocol.TYPE_ERROR, payload));
    }

    /**
     * 发送 REJECTED 包（请求拒绝：在途互斥/冷却）。不写对话历史，客户端 toast 提示后自动消失。
     * reason: cooldown / in_flight。
     */
    private void sendRejected(Player player, String reason, String message) {
        JsonObject payload = new JsonObject();
        payload.addProperty("message", message);
        payload.addProperty("reason", reason);
        send(player, ModProtocol.envelope(ModProtocol.TYPE_REJECTED, payload));
    }

    /**
     * 实时段推送（skill/verdict 段）——payload 的 stages 数组与 conversation.trace 的 stages 同构，
     * 实时段即 trace 段的预写。running 段与终态段同一通道，客户端按 (type, stepId) 合并替换。
     */
    public void sendStagePush(Player player, List<JsonObject> stages) {
        PluginLoggerUtil.debug("Mod通道", "推送实时段 {} 段 → {}", stages.size(), player.getName());
        JsonObject payload = new JsonObject();
        JsonArray arr = new JsonArray(stages.size());
        for (JsonObject stage : stages) arr.add(stage);
        payload.add("stages", arr);
        send(player, ModProtocol.envelope(ModProtocol.TYPE_STAGE_PUSH, payload));
    }

    /**
     * 官方公告同步（面板打开时推）：按接收者权限过滤受众（普通玩家 PLAYER/ALL，
     * admin.info 玩家加 ADMIN）后推全量列表。幂等、无 per-player 状态、客户端不回执；
     * 无公告时也推空数组，保证客户端每次打开面板状态确定。
     */
    public void sendAnnouncementSync(Player player) {
        var service = plugin.getAnnouncementService();
        if (service == null) {
            return;
        }
        boolean adminInfo = PluginPermissionEnum.ADMIN_INFO.hasPermission(player);
        List<AnnouncementMessage> visible = service.getVisible(adminInfo);
        JsonObject payload = new JsonObject();
        JsonArray arr = new JsonArray(visible.size());
        for (AnnouncementMessage message : visible) {
            JsonObject item = new JsonObject();
            item.addProperty("id", message.id());
            item.addProperty("audience", message.audience().name());
            item.addProperty("text", message.text());
            if (message.url() != null && !message.url().isEmpty()) {
                item.addProperty("url", message.url());
            }
            arr.add(item);
        }
        payload.add("announcements", arr);
        send(player, ModProtocol.envelope(ModProtocol.TYPE_ANNOUNCEMENT_SYNC, payload));
    }

    /**
     * 发送对话推荐（原始 List<String>）。
     */
    public void sendRecommend(Player player, List<String> questions) {
        JsonObject payload = new JsonObject();
        JsonArray arr = new JsonArray(questions.size());
        for (String q : questions) arr.add(q);
        payload.add("questions", arr);
        send(player, ModProtocol.envelope(ModProtocol.TYPE_RECOMMEND, payload));
    }

    /**
     * 发送历史记录（打开 UI 时，最近 N 条，原始 Markdown + skill 执行记录穿插）。
     */
    public void sendHistorySync(Player player, Deque<ConversationManager.Message> history) {
        sendHistorySync(player, history, false);
    }

    /**
     * 发送历史记录（clear=true 表示新会话清空——客户端仅在此标记下才允许清空已有内容；
     * 普通空同步（内存/DB 暂时为空等瞬态）客户端保持现有内容，杜绝面板交替清空）。
     */
    public void sendHistorySync(Player player, Deque<ConversationManager.Message> history, boolean clear) {
        JsonObject payload = new JsonObject();
        JsonArray messages = new JsonArray();
        if (clear) {
            payload.addProperty("clear", true);
        }
        int limit = 50;
        // 防御性拷贝：history 是并发写活的 CLD（saveToHistory 在 IO 线程 add/removeFirst），
        // toArray 与 removeFirst 并发可能读到 null 元素，跳过即可
        List<ConversationManager.Message> snapshotList = new ArrayList<>();
        for (ConversationManager.Message msg : history) {
            if (msg != null) {
                snapshotList.add(msg);
            }
        }
        int start = Math.max(0, snapshotList.size() - limit);
        for (int i = start; i < snapshotList.size(); i++) {
            ConversationManager.Message msg = snapshotList.get(i);
            JsonObject m = new JsonObject();
            m.addProperty("role", msg.role);
            m.addProperty("content", msg.content);
            m.addProperty("timestamp", msg.timestamp);
            // 历史消息的执行轨迹（各阶段 reasoning + 技能执行 + 裁决，DB 持久化，重开 UI 可回看）
            if (msg.trace != null && !msg.trace.isEmpty()) {
                m.addProperty("trace", msg.trace);
            }
            // assistant 回复端到端耗时（历史回看耗时标注；user 为 0 不下发）
            if (msg.elapsedMs > 0) {
                m.addProperty("elapsedMs", msg.elapsedMs);
            }
            messages.add(m);
        }
        payload.add("messages", messages);
        send(player, ModProtocol.envelope(ModProtocol.TYPE_HISTORY_SYNC, payload));
    }

    /**
     * NEED_INFO 提示（skill 需补充信息）
     */
    public void sendNeedInfo(Player player, PendingResume pending) {
        JsonObject payload = new JsonObject();
        payload.addProperty("skillName", pending.getSkillName());
        payload.addProperty("action", pending.getAction());
        payload.add("entities", ModProtocol.GSON.toJsonTree(pending.getEntities()));
        payload.addProperty("prompt", pending.getMessage());
        send(player, ModProtocol.envelope(ModProtocol.TYPE_NEED_INFO, payload));
    }

    /**
     * 内存裁剪同步——通知客户端移除顶部 N 条消息（与服务端内存保持一致）。
     * 被裁剪的消息经 HISTORY_LOAD_MORE 从 DB 找回（内存移除 ≠ DB 删除）。
     */
    public void sendHistoryTrim(Player player, int count) {
        JsonObject payload = new JsonObject();
        payload.addProperty("count", count);
        send(player, ModProtocol.envelope(ModProtocol.TYPE_HISTORY_TRIM, payload));
    }

    /**
     * 大 payload 分片发送（每片独立 CHUNK 包，客户端按 msgId+seq 重组）。
     */
    private void sendChunked(Player player, String type, byte[] data) {
        String msgId = UUID.randomUUID().toString();
        String full = new String(data, StandardCharsets.UTF_8);
        int total = (full.length() + ModProtocol.CHUNK_THRESHOLD - 1) / ModProtocol.CHUNK_THRESHOLD;
        for (int i = 0; i < total; i++) {
            int start = i * ModProtocol.CHUNK_THRESHOLD;
            int end = Math.min(start + ModProtocol.CHUNK_THRESHOLD, full.length());
            String fragment = full.substring(start, end);
            JsonObject payload = new JsonObject();
            payload.addProperty("msgId", msgId);
            payload.addProperty("seq", i);
            payload.addProperty("total", total);
            payload.addProperty("type", type);
            payload.addProperty("fragment", fragment);
            JsonObject env = ModProtocol.envelope(ModProtocol.TYPE_CHUNK, payload);
            player.sendPluginMessage(plugin, ModProtocol.CHANNEL, ModProtocol.GSON.toJson(env).getBytes(StandardCharsets.UTF_8));
        }
    }

    @Override
    public void onPluginMessageReceived(String channel, Player player, byte[] message) {
        if (!ModProtocol.CHANNEL.equals(channel)) return;
        JsonObject env;
        try {
            env = JsonParser.parseString(new String(message, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Exception e) {
            PluginLoggerUtil.warn("Mod通道", "玩家 {} 发来无法解析的包", player.getName());
            return;
        }
        String type = env.has("type") ? env.get("type").getAsString() : "";
        JsonObject payload = env.has("payload") ? env.getAsJsonObject("payload") : new JsonObject();

        switch (type) {
            case ModProtocol.TYPE_HELLO_ACK -> handleHelloAck(player, payload);
            case ModProtocol.TYPE_USER_INPUT -> handleUserInput(player, payload);
            case ModProtocol.TYPE_SELECT_RECOMMEND -> handleSelectRecommend(player, payload);
            case ModProtocol.TYPE_PROVIDE_INFO -> handleProvideInfo(player, payload);
            case ModProtocol.TYPE_OPEN_UI -> handleOpenUi(player);
            case ModProtocol.TYPE_CLOSE_UI -> { /* 无服务端动作 */ }
            case ModProtocol.TYPE_STOP_GENERATION -> handleStopGeneration(player);
            case ModProtocol.TYPE_HISTORY_LOAD_MORE -> handleHistoryLoadMore(player, payload);
            case ModProtocol.TYPE_NEW_CONVERSATION -> handleNewConversation(player);
            case ModProtocol.TYPE_COMMAND_EXEC -> handleCommandExec(player, payload);
            case ModProtocol.TYPE_COMMAND_TAB -> handleCommandTab(player, payload);
            case ModProtocol.TYPE_SHARE_REQUEST -> handleShareRequest(player, payload);
            case ModProtocol.TYPE_CONFIG_UPDATE -> handleConfigUpdate(player, payload);
            case ModProtocol.TYPE_OPTION_UPDATE -> handleOptionUpdate(player, payload);
            default -> PluginLoggerUtil.debug("Mod通道", "未知消息类型 {} 来自 {}", type, player.getName());
        }
    }

    private void handleHelloAck(Player player, JsonObject payload) {
        String modVersion = payload.has("modVersion") ? payload.get("modVersion").getAsString() : "unknown";
        int proto = payload.has("protoVersion") ? payload.get("protoVersion").getAsInt() : ModProtocol.PROTO_VERSION;
        if (proto < ModProtocol.MIN_PROTO_VERSION) {
            PluginLoggerUtil.warn("Mod通道", "玩家 {} 的 Mod 协议版本 {} 低于最低要求 {}，降级聊天框", player.getName(), proto, ModProtocol.MIN_PROTO_VERSION);
            return;
        }
        connectionManager.markReady(player.getUniqueId(), modVersion, proto);
        // 握手成功即按能力位初始化玩家联网搜索开关（服主开放时默认开启，否则 /ai skills
        // 看不到 web_search 候选）；玩家在 UI 的后续变更由 OPTION_UPDATE / USER_INPUT 同步。
        ModConnectionManager.Capabilities caps = connectionManager.capabilities();
        optionManager.setWebSearch(player.getUniqueId(), caps.webSearch());
    }

    private void handleUserInput(Player player, JsonObject payload) {
        if (!payload.has("text")) return;
        String text = payload.get("text").getAsString();
        boolean webSearch = payload.has("options") && payload.getAsJsonObject("options").has("webSearch") && payload.getAsJsonObject("options").get("webSearch").getAsBoolean();
        // 深度思考开关（客户端 thinkingLevel=1 时传 deepThinking=true，服务端按模型族映射思考参数）
        boolean deepThinking = payload.has("options") && payload.getAsJsonObject("options").has("deepThinking") && payload.getAsJsonObject("options").get("deepThinking").getAsBoolean();

        optionManager.setWebSearch(player.getUniqueId(), webSearch);
        optionManager.setDeepThinking(player.getUniqueId(), deepThinking);

        // 冷却检查（Mod handler 独立 validator，与聊天/命令各自独立同模式）
        UUID pid = player.getUniqueId();
        if (!modRequestHandler.isCooldownReady(pid)) {
            long remaining = modRequestHandler.getRemainingCooldownSeconds(pid);
            sendRejected(player, "cooldown", I18nService.tr("§c请等待 {} 秒后再试", remaining));
            return;
        }

        // 串行互斥（统一生命周期）：在途拒绝不排队，世代号防取消后迟到产物
        var gen = RequestLifecycleManager.getInstance().tryBegin(pid);
        if (gen.isEmpty()) {
            sendRejected(player, "in_flight", I18nService.tr("§c请等待当前回复完成"));
            return;
        }

        // tryBegin 后的同步段必须受保护：任何异常都要释放互斥（否则该玩家被永久拒绝）
        try {
            modRequestHandler.startCooldown(pid);

            // 回显玩家消息
            JsonObject echo = new JsonObject();
            echo.addProperty("replyId", pid.toString());
            echo.addProperty("content", text);
            send(player, ModProtocol.envelope(ModProtocol.TYPE_USER_ECHO, echo));

            // 异步加载历史后注入（与 ChatListener 同模式）
            ConversationManager convManager = plugin.getConversationManager();
            Deque<ConversationManager.Message> history = convManager.getOrCreateHistory(pid);
            boolean enableAgent = plugin.getConfigManager().isAgentEnabled();

            ConversationPersistenceService persistence = plugin.getPersistenceService();
            if (persistence != null) {
                persistence.loadHistoryIfNeeded(pid, "", loaded -> {
                    ConversationPersistenceService.mergeLoadedHistory(loaded, history);
                    modRequestHandler.handleAIRequest(player, text, history, enableAgent, false, ConversationSourceEnum.MOD, gen.getAsLong());
                }, ConversationSourceEnum.CHAT, ConversationSourceEnum.COMMAND, ConversationSourceEnum.MOD);
            } else {
                modRequestHandler.handleAIRequest(player, text, history, enableAgent, false, ConversationSourceEnum.MOD, gen.getAsLong());
            }
        } catch (Exception e) {
            // 同步段异常：释放互斥 + 拒绝提示（防止互斥泄漏锁死玩家）
            RequestLifecycleManager.getInstance().end(pid, gen.getAsLong());
            sendRejected(player, "in_flight", I18nService.tr("§c请等待当前回复完成"));
            PluginLoggerUtil.error("Mod通道", I18nService.tr("请求注入失败: {}", e.getMessage()), e);
        }
    }

    private void handleSelectRecommend(Player player, JsonObject payload) {
        if (!payload.has("question")) return;
        // 推荐点击等价于 USER_INPUT（复用注入路径）
        String question = payload.get("question").getAsString();
        JsonObject asInput = new JsonObject();
        asInput.addProperty("text", question);
        // 推荐点击带全量玩家开关（webSearch + deepThinking），避免 handleUserInput 把未传的 deepThinking 重置为 false
        JsonObject options = new JsonObject();
        options.addProperty("webSearch", optionManager.isWebSearchEnabled(player.getUniqueId()));
        options.addProperty("deepThinking", optionManager.isDeepThinkingEnabled(player.getUniqueId()));
        asInput.add("options", options);
        handleUserInput(player, asInput);
    }

    private void handleProvideInfo(Player player, JsonObject payload) {
        // NEED_INFO 补全：玩家回复作为普通输入注入（PendingResume 续体逻辑自动生效）
        if (!payload.has("text")) return;
        handleUserInput(player, payload);
    }

    /**
     * 玩家选项即时同步：UI 开关变化时上报，服务端立即更新 optionManager。
     * 这样命令行（/ai skills、/kila）读到的开关状态与 Mod UI 实时一致，
     * 不必等到下次发 USER_INPUT 才同步。
     */
    private void handleOptionUpdate(Player player, JsonObject payload) {
        if (payload.has("webSearch")) {
            optionManager.setWebSearch(player.getUniqueId(), payload.get("webSearch").getAsBoolean());
        }
        if (payload.has("deepThinking")) {
            optionManager.setDeepThinking(player.getUniqueId(), payload.get("deepThinking").getAsBoolean());
        }
    }

    private void handleOpenUi(Player player) {
        // 打开 UI 时推送历史 + 命令清单 + 配置清单（管理员）+ 玩家会话列表（管理员）。
        // 用 getOrCreateHistory 保证内存队列已注册：DB 加载结果合并进内存后跨面板开合保持，
        // 后续打开直接走内存。内存为空时（服务器重启后首次打开/玩家重连）从 DB 异步加载——
        // 新会话粘性标记在 loadHistoryIfNeeded 内部判定（在线期间跳过 DB），与聊天/命令
        // 入口同一条加载链路，Mod 面板与游戏内行为完全一致
        final Deque<ConversationManager.Message> history = plugin.getConversationManager().getOrCreateHistory(player.getUniqueId());
        ConversationPersistenceService persistence = plugin.getPersistenceService();
        if (!history.isEmpty() || persistence == null) {
            sendHistorySync(player, history);
        } else {
            persistence.loadHistoryIfNeeded(player.getUniqueId(), "", loaded -> {
                ConversationPersistenceService.mergeLoadedHistory(loaded, history);
                sendHistorySync(player, history);
            }, ConversationSourceEnum.CHAT, ConversationSourceEnum.COMMAND, ConversationSourceEnum.MOD);
        }
        sendCommandList(player);
        sendConfigList(player);
        sendAnnouncementSync(player);
    }

    /**
     * 历史无限加载：查 DB 中指定时间戳之前的更早消息，以 HISTORY_SYNC 返回（客户端插入顶部）。
     */
    private void handleHistoryLoadMore(Player player, JsonObject payload) {
        long beforeTimestamp = payload.has("beforeTimestamp") ? payload.get("beforeTimestamp").getAsLong() : System.currentTimeMillis();
        // 加载量与服务端 DB→内存加载逻辑对齐（config.yml max_history，条数口径）：面板回看
        // 与「内存里曾有过的量」同源同量。客户端不传 limit（≤0）时用默认；显式传值钳制防滥用
        int configLimit = Math.max(1, plugin.getConfigManager().getMaxHistory());
        int requested = payload.has("limit") ? payload.get("limit").getAsInt() : 0;
        int limit = requested > 0 ? Math.min(requested, 200) : configLimit;
        if (plugin.getDatabaseManager() == null) return;
        CompletableFuture.runAsync(() -> {
            try (var conn = plugin.getDatabaseManager().getConnection()) {
                String sourceFilter = "'chat','command','mod'";
                var dao = new ConversationDao(plugin.getDatabaseManager().getTablePrefix());
                Deque<ConversationManager.Message> older = dao.loadOlder(conn, player.getUniqueId().toString(), "", sourceFilter, beforeTimestamp, limit);
                sendHistorySync(player, older);
            } catch (Exception e) {
                PluginLoggerUtil.warn("Mod通道", I18nService.tr("加载更早历史失败: {}", e.getMessage()));
            }
        }, FoliaCompat.getIOPool());
    }

    /**
     * 新会话（等价 /kila clear）：清内存 + 插件命令历史 + 防回载标记，发空 HISTORY_SYNC。
     * DB 历史不动——玩家滚动到顶经 HISTORY_LOAD_MORE 可回看旧历史。
     */
    private void handleNewConversation(Player player) {
        // 新会话 = 等价 /kila clear（权限门禁一致）：clearAllHistory 含防回载标记，
        // 否则玩家下一句话从 DB 重载整段历史，新会话形同虚设；DB 数据不动，旧历史仍可回看
        if (!PluginPermissionEnum.CLEAR_SELF.hasPermission(player)) {
            sendError(player, plugin.getLanguageManager().getPermissionClearSelf());
            return;
        }
        plugin.getConversationManager().clearAllHistory(player.getUniqueId());
        PluginLoggerUtil.info("命令", plugin.getLanguageManager().replacePlaceholders(plugin.getLanguageManager().getLogClearSelfLogged(), "player", player.getName()));
        sendHistorySync(player, new ArrayDeque<>(), true);
    }

    /**
     * 对话分享（Mod 面板入口）：接收客户端选好的消息列表，生成成书放入背包。
     * 与服务端 /kila share 命令同源校验：配置开关 + 权限 + 100 页上限。
     */
    private void handleShareRequest(Player player, JsonObject payload) {
        // 配置开关（刷书防护入口）
        if (!plugin.getConfigManager().isShareEnabled()) {
            sendShareResult(player, false, "disabled");
            return;
        }
        // 权限
        if (!PluginPermissionEnum.SHARE.hasPermission(player)) {
            sendShareResult(player, false, "no_permission");
            return;
        }
        // 解析客户端消息列表（[role, content] 数组）；畸形包（messages 非数组/元素非对象）落入 catch 返回 failed
        List<ConversationManager.Message> messages = new ArrayList<>();
        try {
            if (payload.has("messages")) {
                for (JsonElement e : payload.getAsJsonArray("messages")) {
                    JsonObject m = e.getAsJsonObject();
                    String role = m.has("role") ? m.get("role").getAsString() : "";
                    String content = m.has("content") ? m.get("content").getAsString() : "";
                    if (content.isEmpty()) continue;
                    messages.add(new ConversationManager.Message(role, content));
                }
            }
            if (messages.isEmpty()) {
                sendShareResult(player, false, "empty");
                return;
            }
            ItemStack book = ShareBookService.createBook(messages);
            var leftover = player.getInventory().addItem(book);
            if (!leftover.isEmpty()) {
                // leftover 的 key 是失败 slot 索引（不保证是 0），遍历 values 全部丢弃
                for (org.bukkit.inventory.ItemStack dropped : leftover.values()) {
                    player.getWorld().dropItem(player.getLocation(), dropped);
                }
                sendShareResult(player, true, "backpack_full");
            } else {
                sendShareResult(player, true, "ok");
            }
        } catch (ShareBookService.ShareLimitException e) {
            sendShareResult(player, false, "too_long");
        } catch (Exception e) {
            PluginLoggerUtil.warn("Mod通道", I18nService.tr("分享生成失败: {}", e.getMessage()));
            sendShareResult(player, false, "failed");
        }
    }

    /**
     * 发送分享结果（success + reason）。
     */
    private void sendShareResult(Player player, boolean success, String reason) {
        JsonObject payload = new JsonObject();
        payload.addProperty("success", success);
        payload.addProperty("reason", reason);
        send(player, ModProtocol.envelope(ModProtocol.TYPE_SHARE_RESULT, payload));
    }

    /**
     * 下发配置清单（白名单项 + 当前值 + 描述）。仅 RELOAD 权限的管理员可见。
     */
    public void sendConfigList(Player player) {
        if (!PluginPermissionEnum.RELOAD.hasPermission(player)) return;
        JsonObject payload = new JsonObject();
        JsonArray configs = new JsonArray();
        var lm = plugin.getLanguageManager();
        for (ModConfigRegistry.ConfigEntry entry : configRegistry.entries()) {
            JsonObject c = new JsonObject();
            c.addProperty("key", entry.key());
            c.addProperty("type", entry.type());
            c.addProperty("value", entry.currentValue());
            c.addProperty("options", "");
            // 描述走 language.yml config.descriptions.<key>
            String desc = lm.getConfigDescription(entry.key());
            c.addProperty("desc", desc);
            configs.add(c);
        }
        payload.add("configs", configs);
        send(player, ModProtocol.envelope(ModProtocol.TYPE_CONFIG_LIST, payload));
    }

    /**
     * 配置更新（C→S）：RELOAD 权限校验 + 类型/范围校验 + 写回 yml + 对应管理器生效。
     */
    private void handleConfigUpdate(Player player, JsonObject payload) {
        if (!PluginPermissionEnum.RELOAD.hasPermission(player)) {
            sendConfigResult(player, false, "no_permission");
            return;
        }
        String key = payload.has("key") ? payload.get("key").getAsString() : "";
        String value = payload.has("value") ? payload.get("value").getAsString() : "";
        ModConfigRegistry.ConfigEntry entry = configRegistry.find(key);
        if (entry == null) {
            sendConfigResult(player, false, "unknown_key");
            return;
        }
        try {
            String error = entry.apply(value);
            if (error != null) {
                sendConfigResult(player, false, error);
                return;
            }
            sendConfigResult(player, true, "ok");
            // 成功后补发清单（客户端刷新显示新值）
            sendConfigList(player);
        } catch (Exception e) {
            PluginLoggerUtil.warn("Mod通道", I18nService.tr("配置更新失败: {}", e.getMessage()));
            sendConfigResult(player, false, "failed");
        }
    }

    /**
     * 发送配置更新结果。
     */
    private void sendConfigResult(Player player, boolean success, String reason) {
        JsonObject payload = new JsonObject();
        payload.addProperty("success", success);
        payload.addProperty("reason", reason);
        send(player, ModProtocol.envelope(ModProtocol.TYPE_CONFIG_RESULT, payload));
    }

    /**
     * 命令执行：Mod 面板以 / 开头输入时触发。
     * ModCommandSender 包装真实玩家，sendMessage 实时转发为 COMMAND_OUTPUT。
     * 同步调 KilacraftCommand.onCommand——与游戏内输入走同一 handler、同一线程路径。
     */
    private void handleCommandExec(Player player, JsonObject payload) {
        String command = payload.has("command") ? payload.get("command").getAsString() : "";
        if (command.isEmpty()) return;
        // 拦截控制台专用命令
        if (command.equalsIgnoreCase("plugins")) {
            sendCommandOutput(player, I18nService.tr("§c该命令仅控制台可用"));
            return;
        }
        // 隐私保护：Mod 面板禁止跨玩家查看对话历史（/kila history <其他玩家>）。
        // AI 是玩家的私人助手，对话内容私密——跨玩家查询保留在控制台（运维高门槛），
        // Mod 面板降低门槛易导致随手偷看 / 账号被盗后全服泄露。
        // 审计需求由 skill_log 覆盖（记录操作不含闲聊内容），无需完整对话历史。
        if (isCrossPlayerHistoryCommand(command, player)) {
            sendCommandOutput(player, I18nService.tr("§cMod 面板不支持查看其他玩家的对话历史，请使用控制台执行此操作"));
            return;
        }
        ModCommandSender sender = new ModCommandSender(player, line -> sendCommandOutput(player, line));
        String[] args = command.split("\\s+");
        try {
            // 直接调 KilacraftCommand 的 onCommand——PluginMessageListener 在主线程回调，安全操作 Bukkit API
            plugin.getCommand("kilacraft").execute(sender, "kila", args);
        } catch (Exception e) {
            sendCommandOutput(player, I18nService.tr("§c命令执行异常: {}", e.getMessage()));
            PluginLoggerUtil.warn("Mod通道", I18nService.tr("命令执行异常: {}", e.getMessage()));
        }
    }

    /**
     * 检测是否为跨玩家 history 命令（/kila history <其他玩家名>）。
     * 支持 "history Steve" / "kila history Steve" 两种传法；history 无参数或参数是自己 → 不拦截。
     */
    private boolean isCrossPlayerHistoryCommand(String command, Player player) {
        String[] tokens = command.split("\\s+");
        // 找 history 子命令的位置（跳过可选的 kila 前缀）
        int start = tokens.length > 0 && tokens[0].equalsIgnoreCase("kila") ? 1 : 0;
        if (start >= tokens.length || !tokens[start].equalsIgnoreCase("history")) return false;
        // 有参数且不是自己的名字 → 跨玩家
        if (tokens.length > start + 1) {
            String target = tokens[start + 1];
            if (target.startsWith("-")) return false; // 标志参数（如 -f）不算跨玩家
            return !target.equalsIgnoreCase(player.getName());
        }
        return false;
    }

    /**
     * 二级参数补全请求——复用 TabCompleter.onTabComplete。
     */
    private void handleCommandTab(Player player, JsonObject payload) {
        String partial = payload.has("partial") ? payload.get("partial").getAsString() : "";
        if (partial.isEmpty()) return;
        ModCommandSender sender = new ModCommandSender(player, line -> {
        });
        String[] args = partial.split("\\s+");
        try {
            var tabCompleter = new TabCompleter();
            List<String> candidates = tabCompleter.onTabComplete(sender, plugin.getCommand("kilacraft"), "kila", args);
            JsonObject p = new JsonObject();
            JsonArray arr = new JsonArray();
            if (candidates != null) {
                for (String c : candidates) arr.add(c);
            }
            p.add("candidates", arr);
            send(player, ModProtocol.envelope(ModProtocol.TYPE_COMMAND_TAB_RSP, p));
        } catch (Exception e) {
            PluginLoggerUtil.debug("Mod通道", "Tab 补全异常: {}", e.getMessage());
        }
    }

    /**
     * 发送命令执行输出（逐条实时转发）。
     */
    private void sendCommandOutput(Player player, String line) {
        JsonObject payload = new JsonObject();
        payload.addProperty("line", line != null ? line : "");
        send(player, ModProtocol.envelope(ModProtocol.TYPE_COMMAND_OUTPUT, payload));
    }

    /**
     * 发送思考内容流式增量。stage 标识当前阶段（INTENT_PHASE1/INTENT_PHASE2/VERDICT/SECONDARY_ANALYSIS/NORMAL_CHAT）。
     */
    public void sendReasoningChunk(Player player, String delta, String stage) {
        JsonObject payload = new JsonObject();
        payload.addProperty("replyId", player.getUniqueId().toString());
        payload.addProperty("delta", delta);
        if (stage != null) payload.addProperty("stage", stage);
        send(player, ModProtocol.envelope(ModProtocol.TYPE_REASONING_CHUNK, payload));
    }

    /**
     * 思考内容段开始。
     */
    public void sendReasoningStart(Player player, String stage) {
        JsonObject payload = new JsonObject();
        payload.addProperty("replyId", player.getUniqueId().toString());
        if (stage != null) payload.addProperty("stage", stage);
        send(player, ModProtocol.envelope(ModProtocol.TYPE_REASONING_START, payload));
    }

    /**
     * 思考内容段结束（正文即将开始）。
     */
    public void sendReasoningEnd(Player player, String stage) {
        JsonObject payload = new JsonObject();
        payload.addProperty("replyId", player.getUniqueId().toString());
        if (stage != null) payload.addProperty("stage", stage);
        send(player, ModProtocol.envelope(ModProtocol.TYPE_REASONING_END, payload));
    }

    /**
     * 下发可执行命令清单（权限过滤 + 中文描述）。
     */
    public void sendCommandList(Player player) {
        JsonObject payload = new JsonObject();
        JsonArray commands = new JsonArray();
        var lm = plugin.getLanguageManager();
        addCommandIfPermitted(commands, player, "reload", "kilacraft.reload", lm.getHelpReload());
        addCommandIfPermitted(commands, player, "clear", "kilacraft.clear.self", lm.getHelpClearSelf());
        addCommandIfPermitted(commands, player, "knowledge", "kilacraft.knowledge", lm.getHelpKnowledge());
        addCommandIfPermitted(commands, player, "personalities", "kilacraft.personalities", lm.getHelpPersonalities());
        addCommandIfPermitted(commands, player, "suggestion", null, lm.getHelpSuggestion());
        addCommandIfPermitted(commands, player, "skills", null, lm.getHelpSkills());
        addCommandIfPermitted(commands, player, "run", null, lm.getHelpRun());
        addCommandIfPermitted(commands, player, "profile", "kilacraft.admin.health", lm.getHelpProfile());
        addCommandIfPermitted(commands, player, "notify", "kilacraft.admin.health", lm.getHelpNotify());
        addCommandIfPermitted(commands, player, "usage", "kilacraft.query.self", lm.getHelpUsage());
        addCommandIfPermitted(commands, player, "history", "kilacraft.query.self", lm.getHelpHistory());
        addCommandIfPermitted(commands, player, "memory", "kilacraft.query.self", lm.getHelpMemory());
        addCommandIfPermitted(commands, player, "doctor", "kilacraft.admin.info", lm.getHelpDoctor());
        addCommandIfPermitted(commands, player, "about", "kilacraft.admin.info", lm.getHelpAbout());
        addCommandIfPermitted(commands, player, "tasks", "kilacraft.tasks", lm.getHelpTasks());
        addCommandIfPermitted(commands, player, "cache", "kilacraft.admin.cache", lm.getHelpCache());
        // announcement 全体可见（refresh 平铺条目按 admin.announcement 门控，与服务端命令判定同源）；
        // chat 与面板自身输入模式语义冲突、plugins 仅控制台、share 有专用分享 UI，三者有意不进命令面板
        addCommandIfPermitted(commands, player, "announcement", null, lm.getHelpAnnouncement());
        // 固定二级命令平铺条目（Mod 面板补全用——命令面板扁平哲学，零导航成本；
        // 动态参数类命令继续走 COMMAND_TAB 二级参数补全）
        addCommandIfPermitted(commands, player, "knowledge reload", "kilacraft.knowledge", lm.getHelpKnowledge());
        addCommandIfPermitted(commands, player, "personalities reload", "kilacraft.personalities", lm.getHelpPersonalities());
        addCommandIfPermitted(commands, player, "announcement refresh", "kilacraft.admin.announcement", lm.getHelpAnnouncement());
        payload.add("commands", commands);
        send(player, ModProtocol.envelope(ModProtocol.TYPE_COMMAND_LIST, payload));
    }

    /**
     * 有权限则添加命令到清单（permission 为 null 表示全体可用）。
     * 描述经 {@link #cleanHelpText} 清洗——language.yml 的 commands 段文案面向游戏内
     * /kila help（含完整命令与 § 色码），Mod 面板只需纯语义描述。
     */
    private void addCommandIfPermitted(JsonArray commands, Player player, String name, String permission, String description) {
        if (permission != null && !player.hasPermission(permission)) return;
        JsonObject cmd = new JsonObject();
        cmd.addProperty("name", name);
        cmd.addProperty("description", cleanHelpText(description));
        commands.add(cmd);
    }

    /**
     * 清洗帮助文案：剥 § 色码，去掉「/kila xxx [参数] - 」命令前缀段，只留语义描述
     * （Mod 面板命令名独立展示，游戏内完整命令属重复信息）。
     */
    private static String cleanHelpText(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String s = raw.replaceAll("(?i)§[0-9a-fk-orx]", "").trim();
        int sep = s.indexOf(" - ");
        return sep >= 0 ? s.substring(sep + 3).trim() : s;
    }

    /**
     * 清理玩家相关状态（退服时由 ModListener 调用）——统一生命周期清理（取消在途 + 释放互斥）。
     */
    public void cleanupPlayer(UUID playerId) {
        RequestLifecycleManager.getInstance().onPlayerQuit(playerId);
    }

    /**
     * 清理资源（onDisable 调用）。
     */
    public void cleanup() {
        if (lifecycleListener != null) {
            var registry = LifecycleHookRegistry.getInstance();
            registry.unregisterRequestHook(lifecycleListener);
            registry.unregisterLlmHook(lifecycleListener);
            registry.unregisterSkillHook(lifecycleListener);
        }
        RequestLifecycleManager.getInstance().clearAll();
    }
}
