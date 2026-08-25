package com.zm.kilacraftAI.service.conversation;

import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.compat.folia.FoliaCompat;
import com.zm.kilacraftAI.db.dao.ConversationSessionDao;
import com.zm.kilacraftAI.db.service.ConversationPersistenceService;
import com.zm.kilacraftAI.i18n.I18nService;
import lombok.Getter;
import lombok.Setter;
import org.bukkit.entity.Player;

import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * 对话管理器（多会话模型）
 * <p>
 * 维护每玩家的会话内存（活跃会话 + 本次登录摸过的会话）、插件命令人格历史（独立体系）、
 * 连续对话模式与最新 AI 回复缓存。会话生命周期：重登默认新会话（不回载 DB）、
 * 切换/恢复是唯一 DB 加载路径、会话行在首条消息时懒创建（标题=首条消息直写）。
 * </p>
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
     * 每玩家的会话内存（登录生命周期内摸过的会话 + 活跃指针）
     */
    private final Map<UUID, PlayerSessions> players = new ConcurrentHashMap<>();

    /**
     * 「无会话 → 创建」路径的 per-player 单飞去重：入口的玩家级互斥随会话化移除后，
     * 这是防并发双建会话的唯一闸门。
     */
    private final Map<UUID, CompletableFuture<SessionRef>> pendingCreates = new ConcurrentHashMap<>();

    /**
     * 每玩家视图操作串行链：切换/恢复/重置等「视图声明」按到达顺序依次执行。
     * 防两类竞态：并发 IO 加载的完成序倒置（后完成者覆盖后声明者的指针与面板同步顺序）、
     * 懒建会话完成时对已被新声明改写的指针的覆写。
     */
    private final Map<UUID, CompletableFuture<Void>> viewChains = new ConcurrentHashMap<>();

    /**
     * 插件命令的历史记录（key: UUID_人格）——人格独立体系，与会话无关
     */
    private final Map<String, Deque<Message>> pluginCommandHistory = new ConcurrentHashMap<>();

    /**
     * AI 最新回复缓存（key: UUID_人格，value: AI 回复内容）
     */
    @Getter
    private final Map<String, String> latestAIResponses = new ConcurrentHashMap<>();

    /**
     * 每个会话历史记录的最大轮数（由配置 max_history 注入，支持热重载）。
     */
    private volatile int maxHistoryRounds = 10;

    /**
     * 会话引用（resolve/switch 的产物：会话 ID + 该会话的内存队列）。
     */
    public record SessionRef(long sessionId, Deque<Message> history) {
    }

    /**
     * 每玩家会话内存：loadedSessions 为本次登录加载过的会话队列（切换不逐出——
     * 后台会话可能有在途请求；容量 = 会话数 × maxHistoryRounds×2 条，可忽略），
     * activeSessionId 为当前选中会话（0 = 无，下一条消息开新会话）。
     */
    private static final class PlayerSessions {
        final ConcurrentHashMap<Long, Deque<Message>> loadedSessions = new ConcurrentHashMap<>();
        volatile long activeSessionId = 0;
    }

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
     * 会话解析——消息入口的统一前置（替代原 getOrCreateHistory + loadHistoryIfNeeded 二连）。
     *
     * <p>preferredSessionId &gt; 0（Mod 显式指定/切换恢复）：内存命中直接回调；否则 IO 线程
     * 校验归属（数据隔离红线：防伪造他人会话 id）并加载最近 N 条。校验失败/DB 不可用回调 null，
     * 由调用方决定降级（入口通常转为「开新会话」或拒绝）。</p>
     *
     * <p>preferredSessionId 为 null/0：内存活跃会话命中直接回调；否则单飞异步创建新会话行
     * （标题 = titleCandidate 截 32 code points）。DB 不可用降级为 0 号内存会话（不持久化）。</p>
     *
     * @param playerId           玩家 UUID
     * @param preferredSessionId 显式会话 ID（null/0 = 活跃会话兜底 → 新建）
     * @param titleCandidate     新会话标题来源（首条消息文本）
     * @param callback           解析完成回调（活跃会话快路径在调用线程；显式会话经视图链 IO 线程）
     */
    public void resolveSession(UUID playerId, Long preferredSessionId, String titleCandidate, Consumer<SessionRef> callback) {
        if (preferredSessionId != null && preferredSessionId > 0) {
            // 显式会话走视图链：与切换/重置声明严格按序执行（内存命中也入链，防完成序倒置）
            enqueueViewTask(playerId, () -> {
                PlayerSessions ps = players.get(playerId);
                if (ps != null) {
                    Deque<Message> loaded = ps.loadedSessions.get(preferredSessionId);
                    if (loaded != null) {
                        setActiveSession(ps, preferredSessionId);
                        callback.accept(new SessionRef(preferredSessionId, loaded));
                        return;
                    }
                }
                callback.accept(loadPreferred(playerId, preferredSessionId));
            });
            return;
        }

        // 无显式指定：活跃会话快路径
        PlayerSessions ps = players.get(playerId);
        if (ps != null && ps.activeSessionId > 0) {
            Deque<Message> loaded = ps.loadedSessions.get(ps.activeSessionId);
            if (loaded != null) {
                callback.accept(new SessionRef(ps.activeSessionId, loaded));
                return;
            }
        }

        // 创建路径：per-player 单飞（并发「无会话」消息等待同一 future，拿到同一 session id）
        CompletableFuture<SessionRef> future = pendingCreates.computeIfAbsent(playerId, k -> CompletableFuture.supplyAsync(() -> createSessionFor(playerId, titleCandidate), FoliaCompat.getIOPool()));
        future.whenComplete((ref, err) -> {
            // 两参条件删除：多消息共享同一 future 时 whenComplete 会重复触发，
            // 无条件 remove 可能误删后续新建的 future（需 reset 交错，窗口极窄仍需堵死）
            pendingCreates.remove(playerId, future);
            if (err != null) {
                PluginLoggerUtil.warn("会话", I18nService.tr("会话创建失败，降级为内存会话: {}"), err.getMessage());
                callback.accept(degradedSessionRef(playerId));
            } else {
                callback.accept(ref);
            }
        });
    }

    /**
     * 创建新会话（IO 线程执行）：INSERT 会话行（标题直写）→ 注册内存 → 置活跃。
     * DB 不可用时降级为 0 号内存会话（0 = 旁路桶，消息本就不持久化）。
     */
    private SessionRef createSessionFor(UUID playerId, String titleCandidate) {
        long sid = 0;
        ConversationPersistenceService persistence = persistenceService;
        if (persistence != null) {
            try {
                sid = persistence.createSession(playerId, titleCandidate);
            } catch (Exception e) {
                PluginLoggerUtil.warn("会话", I18nService.tr("会话创建失败，降级为内存会话: {}"), e.getMessage());
            }
        }
        PlayerSessions ps = players.computeIfAbsent(playerId, k -> new PlayerSessions());
        if (sid > 0) {
            // 条件置位：建会话期间玩家可能已声明其他视图（切换/恢复改写指针），此时不覆写。
            // 本消息仍绑定新会话（ref 返回值传递），视图指针尊重最新声明
            synchronized (ps) {
                if (ps.activeSessionId == 0) {
                    ps.activeSessionId = sid;
                }
            }
        }
        Deque<Message> deque = ps.loadedSessions.computeIfAbsent(sid, k -> new ConcurrentLinkedDeque<>());
        trimHistory(deque);
        return new SessionRef(sid, deque);
    }

    /**
     * DB 不可用的降级会话引用（0 号内存会话，per-player）。
     */
    private SessionRef degradedSessionRef(UUID playerId) {
        PlayerSessions ps = players.computeIfAbsent(playerId, k -> new PlayerSessions());
        Deque<Message> deque = ps.loadedSessions.computeIfAbsent(0L, k -> new ConcurrentLinkedDeque<>());
        return new SessionRef(0, deque);
    }

    /**
     * 加载指定会话（IO 线程执行）：归属校验 → 加载最近 N 条 → 注册内存 → 置活跃。
     * 校验失败 / DB 不可用 / 加载异常返回 null。
     */
    private SessionRef loadPreferred(UUID playerId, long sessionId) {
        ConversationPersistenceService persistence = persistenceService;
        if (persistence == null || sessionId <= 0) {
            return null;
        }
        try {
            if (!persistence.isSessionOwnedBy(sessionId, playerId)) {
                return null;
            }
            int limit = Math.max(1, maxHistoryRounds);
            Deque<Message> loaded = persistence.loadSessionMessages(sessionId, limit);
            PlayerSessions ps = players.computeIfAbsent(playerId, k -> new PlayerSessions());
            Deque<Message> deque = ps.loadedSessions.computeIfAbsent(sessionId, k -> new ConcurrentLinkedDeque<>());
            deque.clear();
            deque.addAll(loaded);
            setActiveSession(ps, sessionId);
            return new SessionRef(sessionId, deque);
        } catch (Exception e) {
            PluginLoggerUtil.warn("会话", I18nService.tr("会话历史加载失败: {}"), e.getMessage());
            return null;
        }
    }

    /**
     * 切换到指定会话（命令 / Mod SESSION_SWITCH / OPEN_UI 声明共用）：归属校验 + 加载 + 置活跃
     * （= 视图选中）。经视图链按声明顺序执行；成功回调 SessionRef，失败（不存在/不归属/DB 不可用）
     * 回调 null。
     */
    public void switchSession(UUID playerId, long sessionId, Consumer<SessionRef> callback) {
        enqueueViewTask(playerId, () -> {
            PlayerSessions ps = players.get(playerId);
            if (ps != null) {
                Deque<Message> loaded = ps.loadedSessions.get(sessionId);
                if (loaded != null) {
                    setActiveSession(ps, sessionId);
                    callback.accept(new SessionRef(sessionId, loaded));
                    return;
                }
            }
            callback.accept(loadPreferred(playerId, sessionId));
        });
    }

    /**
     * 把视图任务追加到玩家视图链尾：严格按声明顺序执行（后声明不抢跑），任务异常不阻断链条。
     * orTimeout 兜底：IO 池饱和静默丢弃任务时 future 永不完成，链会被毒化——超时强制推进，
     * 最坏延迟一个窗口后恢复。
     */
    void enqueueViewTask(UUID playerId, Runnable task) {
        viewChains.compute(playerId, (k, prev) -> {
            CompletableFuture<Void> base = prev != null ? prev : CompletableFuture.completedFuture(null);
            return base.handle((r, t) -> null).thenRunAsync(task, FoliaCompat.getIOPool()).orTimeout(30, TimeUnit.SECONDS).handle((r, t) -> null);
        });
    }

    /**
     * 指针写统一走 ps 锁：与 {@link #createSessionFor} 的条件置位互斥，保证读-判-写不被插队。
     */
    private static void setActiveSession(PlayerSessions ps, long sessionId) {
        synchronized (ps) {
            ps.activeSessionId = sessionId;
        }
    }

    /**
     * 开启新会话（带完成回调）：onComplete 经视图链在此前所有视图声明（含在途加载）落地后触发，
     * 供调用方按正确顺序发送面板同步（新会话空 sync 必须晚于在途切换的 sync）。
     */
    public void resetToNewSession(UUID playerId, Runnable onComplete) {
        enqueueViewTask(playerId, () -> {
            PlayerSessions ps = players.get(playerId);
            if (ps != null) {
                setActiveSession(ps, 0L);
            }
            if (onComplete != null) {
                onComplete.run();
            }
        });
    }

    /**
     * 当前活跃会话 ID（0 = 无，下一条消息开新会话）。
     */
    public long getActiveSessionId(UUID playerId) {
        PlayerSessions ps = players.get(playerId);
        return ps != null ? ps.activeSessionId : 0;
    }

    /**
     * 获取活跃会话的内存队列（只读用途，如 /kila share）；无活跃会话返回 null。
     */
    public Deque<Message> getHistory(UUID playerId) {
        PlayerSessions ps = players.get(playerId);
        if (ps == null || ps.activeSessionId == 0) {
            return ps != null ? ps.loadedSessions.get(0L) : null;
        }
        return ps.loadedSessions.get(ps.activeSessionId);
    }

    /**
     * 获取玩家会话列表（透传持久化层；DB 不可用返回空表）。
     */
    public List<ConversationSessionDao.SessionEntry> listSessions(UUID playerId, int offset, int limit) {
        ConversationPersistenceService persistence = persistenceService;
        if (persistence == null) {
            return List.of();
        }
        return persistence.listSessions(playerId, offset, limit);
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
     * <p>容量 = {@code maxHistoryRounds * 2} 条（配置以轮为单位，1 轮 = user + assistant 2 条）。
     * 按会话独立执行——多会话并发下互不影响。</p>
     */
    private void trimHistory(Deque<Message> deque) {
        int maxSize = maxHistoryRounds * 2;
        while (deque.size() > maxSize) {
            deque.pollFirst();
        }
    }

    /**
     * 保存 AI 回复到最新回复缓存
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
     * 玩家加入：防御性清空会话内存。quit 与建会话 future 的竞态可能残留幽灵注册
     * （future 在 quit 清理后才完成，把 PlayerSessions 重新挂回 map），破坏「重登默认新会话」
     * 不变量——join 时兜底归零，保证任何时序下新登录都从干净状态开始。
     */
    public void onPlayerJoin(UUID playerId) {
        players.remove(playerId);
        pendingCreates.remove(playerId);
        viewChains.remove(playerId);
    }

    /**
     * 玩家退出游戏时清理相关状态
     *
     * <p>先 flush 持久化 → 再清理内存，确保不丢数据。会话内存全清（选中权归客户端进程，
     * 重连经 OPEN_UI 声明恢复；DB 留存完整历史）。</p>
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

        // 3. 会话内存全清（活跃指针 + 已加载会话队列 + 视图链）
        players.remove(playerId);
        pendingCreates.remove(playerId);
        viewChains.remove(playerId);

        // 4. 清理插件人格历史与最新AI回复缓存（人格体系与登录生命周期绑定）
        clearPluginHistory(playerId);
        latestAIResponses.keySet().removeIf(key -> key.startsWith(playerId.toString()));
    }
}
