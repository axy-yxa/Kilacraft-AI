package com.zm.kilacraftAI.service.lifecycle;

import com.zm.kilacraftAI.service.conversation.SessionKey;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 跨请求的副作用操作签名缓存（per-player）——防断点续传时重复执行已 committed 的不可逆操作。
 *
 * <p>trace 历史是主防线，本缓存是代码兜底（LLM 忽略历史仍编排已执行副作用时硬挡）。
 * 内存态、不持久化——进程重启丢，由 trace 历史兜底。</p>
 *
 * <p>生命周期以"完整逻辑任务"为界：请求正常完成（DONE/FALLBACK）清空，中断保留供续传兜底。
 * 签名基于解析后的实体参数——同 skill+action 不同参数视为不同操作。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-12
 */
public final class CommittedActionCache {

    private static final CommittedActionCache INSTANCE = new CommittedActionCache();

    private final Map<SessionKey, Set<String>> cache = new ConcurrentHashMap<>();

    private CommittedActionCache() {
    }

    public static CommittedActionCache getInstance() {
        return INSTANCE;
    }

    /**
     * 某操作签名是否已 committed（TaskExecutor 执行前调用，命中则跳过防重复）。
     */
    public boolean isCommitted(UUID playerId, long sessionId, String signature) {
        if (playerId == null || signature == null) return false;
        Set<String> set = cache.get(new SessionKey(playerId, sessionId));
        return set != null && set.contains(signature);
    }

    /**
     * 记录某操作的 committed 签名（裁决 committed 标注的步骤执行后调用）。
     */
    public void commit(UUID playerId, long sessionId, String signature) {
        if (playerId == null || signature == null) return;
        cache.computeIfAbsent(new SessionKey(playerId, sessionId), k -> ConcurrentHashMap.newKeySet()).add(signature);
    }

    /**
     * 请求正常完成（DONE/FALLBACK）时清空该玩家全部签名——逻辑任务边界。
     * 中断路径不调用（保留签名供续传兜底）。
     */
    public void clearOnRequestComplete(UUID playerId, long sessionId) {
        if (playerId != null) cache.remove(new SessionKey(playerId, sessionId));
    }

    /**
     * 玩家下线时清理（防泄漏）。
     */
    public void onPlayerQuit(UUID playerId) {
        if (playerId != null) cache.keySet().removeIf(k -> k.playerId().equals(playerId));
    }

    /**
     * 清空全部缓存（onDisable 用——静态单例跨插件 reload 存活，旧签名会错误抑制重载后的续传执行）。
     */
    public void clearAll() {
        cache.clear();
    }
}
