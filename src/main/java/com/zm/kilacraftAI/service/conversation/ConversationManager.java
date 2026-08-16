package com.zm.kilacraftAI.service.conversation;

import com.zm.kilacraftAI.db.service.ConversationPersistenceService;
import lombok.Getter;
import lombok.Setter;
import org.bukkit.entity.Player;

import java.util.Deque;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;

/**
 * 对话管理器
 * <p>
 * 维护玩家与插件命令的内存历史（截断到配置上限）、连续对话模式状态、/kila clear 粘性标记与最新 AI 回复缓存。
 *
 * @author Zm_Mmm
 * @since 2026-03-26
 */
public class ConversationManager {

    /**
     * 对话持久化服务（可选，由 KilacraftAI 注入）
     */
    @Setter
    private ConversationPersistenceService persistenceService;

    /**
     * 玩家连续对话模式状态（线程安全，ChatListener 异步线程 + 主线程并发访问）
     */
    private final Map<UUID, Boolean> chatMode = new ConcurrentHashMap<>();

    /**
     * 玩家历史对话记录（普通命令和聊天模式）
     */
    private final Map<UUID, Deque<Message>> history = new ConcurrentHashMap<>();

    /**
     * 插件命令的历史记录（key: UUID_人格）
     */
    private final Map<String, Deque<Message>> pluginCommandHistory = new ConcurrentHashMap<>();

    /**
     * 已执行 clear 的玩家集合（粘性标记：设置后保持到玩家退出时清除）
     * <p>
     * 玩家执行 /kila clear 后加入此集合，阻止 {@link com.zm.kilacraftAI.db.service.ConversationPersistenceService#loadHistoryIfNeeded}
     * 从 DB 加载旧历史。
     * </p>
     */
    private final Set<UUID> clearedPlayers = ConcurrentHashMap.newKeySet();

    /**
     * AI 最新回复缓存（key: UUID_人格，value: AI 回复内容）
     */
    @Getter
    private final Map<String, String> latestAIResponses = new ConcurrentHashMap<>();

    /**
     * 消息记录类
     *
     * <p>{@code timestamp} 是消息创建时间戳（ms）：内存写入取 {@code System.currentTimeMillis()}，
     * DB 加载取 {@code created_at} 列。供 Mod 端耗时标注与历史分页时间窗口查询使用。</p>
     *
     * <p>{@code trace} 存对话级执行轨迹 JSON（各阶段 reasoning + 技能执行 + 裁决），
     * 随请求终态一次性写入（SchemaManager v3），加载时从 DB 读取。</p>
     *
     * <p>{@code elapsedMs} 是 assistant 回复的端到端耗时（ms，请求开始→输出完成）；
     * user 消息为 0。DB 持久化于 {@code elapsed_ms} 列，供历史回看耗时标注（当前会话由客户端本地计时）。</p>
     */
    @Getter
    public static class Message {
        public final String role;
        public final String content;
        public final long timestamp;
        public final String trace;
        public final long elapsedMs;

        public Message(String role, String content) {
            this(role, content, System.currentTimeMillis(), null, 0);
        }

        public Message(String role, String content, long timestamp) {
            this(role, content, timestamp, null, 0);
        }

        public Message(String role, String content, long timestamp, String trace) {
            this(role, content, timestamp, trace, 0);
        }

        public Message(String role, String content, long timestamp, String trace, long elapsedMs) {
            this.role = role;
            this.content = content;
            this.timestamp = timestamp;
            this.trace = trace;
            this.elapsedMs = elapsedMs;
        }

    }

    /**
     * 每个玩家历史记录的最大轮数（由配置 max_history 注入，支持热重载）。
     */
    private volatile int maxHistoryRounds = 10;

    /**
     * 注入 max_history 配置值（轮），钳制到 0-100。
     */
    public void setMaxHistoryRounds(int rounds) {
        this.maxHistoryRounds = Math.max(0, Math.min(100, rounds));
    }

    /**
     * 读取当前 maxHistoryRounds。
     */
    int getMaxHistoryRoundsForTest() {
        return maxHistoryRounds;
    }

    /**
     * 设置玩家的连续对话模式状态
     *
     * @param playerId 玩家 UUID
     * @param enabled  是否启用
     */
    public void setChatMode(UUID playerId, boolean enabled) {
        chatMode.put(playerId, enabled);
    }

    /**
     * 检查玩家是否处于连续对话模式
     *
     * @param playerId 玩家 UUID
     * @return 是否处于连续对话模式
     */
    public boolean isInChatMode(UUID playerId) {
        return chatMode.getOrDefault(playerId, false);
    }

    /**
     * 获取或创建玩家的历史记录，并自动截断超出上限的旧记录
     *
     * @param playerId 玩家 UUID
     * @return 历史记录队列
     */
    public Deque<Message> getOrCreateHistory(UUID playerId) {
        Deque<Message> deque = history.computeIfAbsent(playerId, k -> new ConcurrentLinkedDeque<>());
        trimHistory(deque);
        return deque;
    }

    /**
     * 获取玩家的历史记录（只读，不创建）
     * <p>用于判断历史是否存在，如 ConversationPersistenceService 的 DB 加载决策。</p>
     *
     * @param playerId 玩家 UUID
     * @return 历史记录队列，不存在则返回 null
     */
    public Deque<Message> getHistory(UUID playerId) {
        return history.get(playerId);
    }

    /**
     * 清除玩家的普通对话历史记录
     *
     * @param playerId 玩家 UUID
     */
    public void clearHistory(UUID playerId) {
        history.remove(playerId);
    }

    /**
     * 获取或创建插件命令的历史记录，并自动截断超出上限的旧记录
     *
     * @param historyKey 历史记录 key（格式：UUID_人格）
     * @return 历史记录队列
     */
    public Deque<Message> getOrCreatePluginHistory(String historyKey) {
        Deque<Message> deque = pluginCommandHistory.computeIfAbsent(historyKey, k -> new ConcurrentLinkedDeque<>());
        trimHistory(deque);
        return deque;
    }

    /**
     * 获取插件命令历史记录
     *
     * @param historyKey 历史记录 key（格式：UUID_人格）
     * @return 历史记录队列，如果不存在则返回 null
     */
    public Deque<Message> getPluginHistory(String historyKey) {
        return pluginCommandHistory.get(historyKey);
    }

    /**
     * 清除指定玩家的插件命令历史记录
     *
     * @param playerId 玩家 UUID
     */
    public void clearPluginHistory(UUID playerId) {
        pluginCommandHistory.entrySet().removeIf(entry -> entry.getKey().startsWith(playerId.toString()));
    }

    /**
     * 截断历史记录到最大容量（从头部移除最旧记录）。
     * <p>容量 = {@code maxHistoryRounds * 2} 条（配置以轮为单位，1 轮 = user + assistant 2 条）。</p>
     */
    private void trimHistory(Deque<Message> deque) {
        int maxSize = maxHistoryRounds * 2;
        while (deque.size() > maxSize) {
            deque.pollFirst();
        }
    }

    /**
     * 清除指定玩家的所有历史记录（包括普通和插件命令），并标记为 cleared
     * <p>
     * cleared 标记会阻止后续 {@code loadHistoryIfNeeded} 从 DB 加载旧历史，
     * 使玩家从空白上下文开始新对话。标记在线期间保持，玩家退出时清除。
     * </p>
     *
     * @param playerId 玩家 UUID
     */
    public void clearAllHistory(UUID playerId) {
        clearHistory(playerId);
        clearPluginHistory(playerId);
        clearedPlayers.add(playerId);
    }

    /**
     * 玩家是否执行过新会话（/kila clear、Mod 新会话）。
     * <p>
     * 标记粘性：在线期间永久生效（DB 历史不再回载，新会话语义完整），玩家退出时由
     * {@code onPlayerQuit} 重置——重新上线恢复正常加载。
     * </p>
     *
     * @param playerId 玩家 UUID
     * @return true 表示该玩家执行过新会话，应跳过 DB 加载
     */
    public boolean isCleared(UUID playerId) {
        return clearedPlayers.contains(playerId);
    }

    /**
     * 保存 AI 回复到最新回复缓存
     * <p>
     * 在对话结束时调用，保存 AI 的最新回复
     * </p>
     *
     * @param playerId    玩家 UUID
     * @param personality 人偶类型
     * @param response    AI 回复内容
     */
    public void saveLatestAIResponse(UUID playerId, String personality, String response) {
        String key = generatePluginHistoryKey(playerId, personality);
        latestAIResponses.put(key, response);
    }

    /**
     * 获取并清除 AI 最新回复
     * <p>
     * 用于自定义占位符解析，获取后会清除该回复
     * </p>
     *
     * @param playerId    玩家 UUID
     * @param personality 人偶类型
     * @return AI 回复内容，如果不存在则返回 null
     */
    public String pollLatestAIResponse(UUID playerId, String personality) {
        String key = generatePluginHistoryKey(playerId, personality);
        return latestAIResponses.remove(key);
    }

    /**
     * 生成插件命令历史记录键
     *
     * @param playerId    玩家 UUID
     * @param personality 人偶类型
     * @return 历史记录键（格式：UUID_人格）
     */
    private String generatePluginHistoryKey(UUID playerId, String personality) {
        return playerId.toString() + "_" + personality;
    }

    /**
     * 玩家退出游戏时清理相关状态
     *
     * <p>先 flush 持久化 → 再清理内存，确保不丢数据</p>
     *
     * @param player 退出游戏的玩家
     */
    public void onPlayerQuit(Player player) {
        UUID playerId = player.getUniqueId();

        // 1. 先将内存中的历史异步写入 DB
        if (persistenceService != null) {
            persistenceService.flushPlayer(playerId);
        }

        // 2. 退出连续对话模式
        chatMode.remove(playerId);

        // 3. 清理离线玩家的历史记录，释放内存
        clearAllHistory(playerId);

        // 4. 清理最新AI回复缓存
        latestAIResponses.keySet().removeIf(key -> key.startsWith(playerId.toString()));

        // 5. 清理 cleared 标记（下线后再上线应正常加载 DB 历史）
        clearedPlayers.remove(playerId);
    }
}
