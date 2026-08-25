package com.zm.kilacraftAI.skills.framework.resume;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.config.ConfigManager;
import com.zm.kilacraftAI.service.conversation.SessionKey;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;
import java.util.function.LongSupplier;

/**
 * 待确认续体管理器（框架内部，不进 SPI Jar）。
 *
 * <p>每玩家每会话一个槽位（SessionKey 键控，双会话确认流并存互不覆盖）：needInfo 时由
 * {@link com.zm.kilacraftAI.skills.framework.SkillManager} 写入（{@link #save}），
 * 玩家下轮确认/补值时由 {@code AIRequestHandler} 经 {@link #claim} 原子认领并恢复执行。claim 走
 * {@code ConcurrentHashMap.remove}，保证同一槽位不会被并发重复消费。</p>
 *
 * <p>镜像 {@link com.zm.kilacraftAI.skills.framework.SkillSecurityFilter}：
 * 私有构造 + static 缓存 + {@code getInstance()} 单例 + Listener。</p>
 *
 * @author Zm_Mmm
 * @since 2026-06-17
 */
public class PendingResumeManager implements Listener {

    private static final PendingResumeManager INSTANCE = new PendingResumeManager();

    private static final Map<SessionKey, PendingResume> SLOTS = new ConcurrentHashMap<>();

    /**
     * claim 时暂存的 round，供本次恢复执行若再次 needInfo 时由 {@link #save} 继承（round+1），
     * 使 maxRounds 能正确计数恢复轮次。随 {@link #clear} 一并清理。
     */
    private static final Map<SessionKey, Integer> RESUME_CARRY = new ConcurrentHashMap<>();

    /**
     * 槽位清理回调（业务方向注册，如文件编辑暂存与续体槽位同生命周期清理）。
     * 框架不感知具体实现——避免 resume 框架反向依赖业务服务层。
     */
    private static final List<BiConsumer<UUID, Long>> CLEANUP_CALLBACKS = new CopyOnWriteArrayList<>();

    /**
     * 注册清理回调：玩家槽位被 clear/cancel/下线清理时同步收到玩家 ID。
     * 回调异常被隔离，不影响槽位清理主路径。
     */
    public static void registerCleanupCallback(BiConsumer<UUID, Long> callback) {
        if (callback != null) {
            CLEANUP_CALLBACKS.add(callback);
        }
    }

    private static void fireCleanupCallbacks(UUID playerId, long sessionId) {
        for (BiConsumer<UUID, Long> callback : CLEANUP_CALLBACKS) {
            try {
                callback.accept(playerId, sessionId);
            } catch (Throwable t) {
                PluginLoggerUtil.debug("续体", "清理回调异常: {}", t.getMessage());
            }
        }
    }

    /**
     * 可注入时钟（测试用），生产代码经 {@link #now()} 读取。
     */
    private LongSupplier clock = System::currentTimeMillis;

    private PendingResumeManager() {
    }

    public static PendingResumeManager getInstance() {
        return INSTANCE;
    }

    /**
     * 测试用：注入可控时钟。
     */
    static void setTestClock(LongSupplier clock) {
        INSTANCE.clock = clock;
    }

    /**
     * 测试用：恢复系统时钟。
     */
    static void resetTestClock() {
        INSTANCE.clock = System::currentTimeMillis;
    }

    private long now() {
        return clock.getAsLong();
    }

    /**
     * 保存或刷新续体。同 skill+action 视为刷新（round+1），否则覆盖为 round=0。
     * round 超过 maxRounds 时拒绝写入并清空。
     */
    public void save(UUID playerId, long sessionId, String skill, String action, Map<String, String> entities, String message) {
        if (!isEnabled() || playerId == null) {
            return;
        }
        long ts = now();
        long ttl = ttlMillis();
        int maxRounds = maxRounds();

        // 优先继承 claim 暂存的 round（恢复执行内再次 needInfo）；否则按同 op 刷新；否则 0
        SessionKey key = new SessionKey(playerId, sessionId);
        int round = 0;
        Integer carried = RESUME_CARRY.remove(key);
        if (carried != null) {
            round = carried + 1;
        } else {
            PendingResume existing = SLOTS.get(key);
            if (existing != null && sameOp(existing, skill, action)) {
                round = existing.getRound() + 1;
            }
        }
        if (round > maxRounds) {
            SLOTS.remove(key);
            PluginLoggerUtil.warn("续体", "玩家 {} 的待确认续体 {}.{} 超过最大恢复次数 {}，已清空以防死循环", playerId, skill, action, maxRounds);
            return;
        }

        PendingResume slot = new PendingResume(playerId, skill, action, entities != null ? new HashMap<>(entities) : new HashMap<>(), message, ts, ts + ttl, round);
        SLOTS.put(key, slot);
        PluginLoggerUtil.debug("续体", "保存待确认续体：{}.{}（round={}，TTL={}ms）", skill, action, round, ttl);
    }

    /**
     * 读取活跃续体（非消费），过期则清空并返回 null。恢复执行须用 {@link #claim}。
     */
    public PendingResume get(UUID playerId, long sessionId) {
        if (playerId == null || !isEnabled()) {
            return null;
        }
        SessionKey key = new SessionKey(playerId, sessionId);
        PendingResume slot = SLOTS.get(key);
        if (slot == null) {
            return null;
        }
        if (slot.isExpired(now())) {
            SLOTS.remove(key);
            PluginLoggerUtil.debug("续体", "玩家 {} 的待确认续体已过期，已清空", playerId);
            return null;
        }
        return slot;
    }

    /**
     * 原子认领（remove-and-return）并暂存 round。已过期或已被认领返回 null。
     */
    public PendingResume claim(UUID playerId, long sessionId) {
        if (playerId == null || !isEnabled()) {
            return null;
        }
        SessionKey key = new SessionKey(playerId, sessionId);
        PendingResume slot = SLOTS.remove(key);
        if (slot == null) {
            return null;
        }
        if (slot.isExpired(now())) {
            PluginLoggerUtil.debug("续体", "玩家 {} 的待确认续体认领时发现已过期", playerId);
            RESUME_CARRY.remove(key);
            return null;
        }
        RESUME_CARRY.put(key, slot.getRound());
        return slot;
    }

    /**
     * 清除玩家续体（含暂存 round）。
     */
    public void clear(UUID playerId, long sessionId) {
        if (playerId != null) {
            SessionKey key = new SessionKey(playerId, sessionId);
            SLOTS.remove(key);
            RESUME_CARRY.remove(key);
            fireCleanupCallbacks(playerId, sessionId);
        }
    }

    /**
     * 取消玩家续体（语义同 {@link #clear}）。
     */
    public void cancel(UUID playerId, long sessionId) {
        clear(playerId, sessionId);
    }

    /**
     * 清除全部续体（onDisable 用）。
     */
    public void clearAll() {
        int n = SLOTS.size();
        SLOTS.clear();
        RESUME_CARRY.clear();
        if (n > 0) {
            PluginLoggerUtil.debug("续体", "插件卸载，清除全部 {} 个待确认续体", n);
        }
    }

    /**
     * 清理过期续体（reaper 周期调用）。
     *
     * @return 本次清理移除的条目数
     */
    public int cleanupExpired() {
        long ts = now();
        int removed = 0;
        Iterator<Map.Entry<SessionKey, PendingResume>> it = SLOTS.entrySet().iterator();
        while (it.hasNext()) {
            if (it.next().getValue().isExpired(ts)) {
                it.remove();
                removed++;
            }
        }
        return removed;
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        SLOTS.keySet().removeIf(k -> {
            if (k.playerId().equals(id)) {
                fireCleanupCallbacks(id, k.sessionId());
                return true;
            }
            return false;
        });
        RESUME_CARRY.keySet().removeIf(k -> k.playerId().equals(id));
    }

    /**
     * 测试用配置覆盖（非 null 时优先于真实 config）。
     */
    private volatile Boolean enabledOverride;
    private volatile Integer ttlSecondsOverride;
    private volatile Integer maxRoundsOverride;

    /**
     * 测试用：注入配置覆盖。
     */
    static void setTestConfig(Boolean enabled, Integer ttlSeconds, Integer maxRounds) {
        INSTANCE.enabledOverride = enabled;
        INSTANCE.ttlSecondsOverride = ttlSeconds;
        INSTANCE.maxRoundsOverride = maxRounds;
    }

    /**
     * 测试用：清除配置覆盖。
     */
    static void resetTestConfig() {
        INSTANCE.enabledOverride = null;
        INSTANCE.ttlSecondsOverride = null;
        INSTANCE.maxRoundsOverride = null;
    }

    private boolean isEnabled() {
        if (enabledOverride != null) return enabledOverride;
        ConfigManager cfg = config();
        return cfg == null || cfg.isPendingResumeEnabled();
    }

    private long ttlMillis() {
        int seconds = ttlSecondsOverride != null ? ttlSecondsOverride : defaultTtlSeconds();
        return Math.max(1, seconds) * 1000L;
    }

    private int maxRounds() {
        int max = maxRoundsOverride != null ? maxRoundsOverride : defaultMaxRounds();
        return Math.max(1, max);
    }

    private int defaultTtlSeconds() {
        ConfigManager cfg = config();
        return cfg == null ? 300 : cfg.getPendingResumeTtlSeconds();
    }

    private int defaultMaxRounds() {
        ConfigManager cfg = config();
        return cfg == null ? 5 : cfg.getPendingResumeMaxRounds();
    }

    private ConfigManager config() {
        KilacraftAI plugin = KilacraftAI.getInstance();
        return plugin == null ? null : plugin.getConfigManager();
    }

    private static boolean sameOp(PendingResume existing, String skill, String action) {
        return Objects.equals(existing.getSkillName(), skill) && Objects.equals(existing.getAction(), action);
    }
}
