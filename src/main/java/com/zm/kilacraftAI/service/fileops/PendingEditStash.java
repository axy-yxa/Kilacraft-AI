package com.zm.kilacraftAI.service.fileops;

import com.zm.kilacraftAI.service.conversation.SessionKey;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * 待确认编辑暂存——apply_intent 的「预览=应用」保证。
 *
 * <p>needInfo 返回前把推导出的精确 patch 暂存；玩家确认重放时 claim 取出并原样落盘——
 * 落盘的永远是玩家见过的那份预览，消除无状态重放的采样差异，顺带省去重放的两次内环
 * LLM 调用。暂存落空（过期/插件重启）时调用方重新推导并<b>重新预览</b>，绝不直接落盘
 * 未见过的 patch——写确认（服主看到的就是将写入的）由此绝对化。</p>
 *
 * <p>每玩家单槽（与 PendingResumeManager 单槽位语义一致，同时至多一个待确认）。
 * claim 一次性取出（get-and-remove），落盘失败不回填——apply 的确定性校验是最后防线，
 * 失败即要求重新预览。TTL 每次写入时从 supplier 现读（热重载友好）；
 * 过期条目在 claim 与暂存时双路径清理（纯惰性会因玩家不再操作而残留），无后台线程。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-18
 */
public final class PendingEditStash {

    /**
     * 暂存的一次待确认编辑（推导完成、dryRun 校验通过的精确 patch）。
     */
    public record StashedEdit(String action, String file, String oldText, String newText, String baseFingerprint) {
        public StashedEdit(String file, String oldText, String newText) {
            this("apply_intent", file, oldText, newText, null);
        }

        public StashedEdit(String file, String oldText, String newText, String baseFingerprint) {
            this("apply_intent", file, oldText, newText, baseFingerprint);
        }
    }

    private record Entry(StashedEdit edit, long expireAtMillis) {
    }

    private final ConcurrentHashMap<SessionKey, Entry> slots = new ConcurrentHashMap<>();
    private final LongSupplier ttlSecondsSupplier;

    /**
     * @param ttlSecondsSupplier TTL 秒数现读（支持热重载）
     */
    public PendingEditStash(LongSupplier ttlSecondsSupplier) {
        this.ttlSecondsSupplier = ttlSecondsSupplier;
    }

    /**
     * 暂存（同玩家旧条目被覆盖——单槽语义）。每次暂存时顺带扫除全部过期条目：
     * 未确认的预览槽位若只靠 claim 惰性清理，玩家不再发起该操作时槽位永驻内存。
     */
    public void put(UUID playerId, long sessionId, StashedEdit edit) {
        long ttl = Math.max(0, ttlSecondsSupplier.getAsLong());
        long now = System.currentTimeMillis();
        slots.entrySet().removeIf(e -> now >= e.getValue().expireAtMillis());
        slots.put(new SessionKey(playerId, sessionId), new Entry(edit, now + TimeUnit.SECONDS.toMillis(ttl)));
    }

    /**
     * 一次性取出：命中且未过期返回暂存编辑；空/过期返回 null（条目已移除，惰性清理）。
     */
    public StashedEdit claim(UUID playerId, long sessionId) {
        Entry entry = slots.remove(new SessionKey(playerId, sessionId));
        if (entry == null || System.currentTimeMillis() >= entry.expireAtMillis()) {
            return null;
        }
        return entry.edit();
    }

    /**
     * 取消/下线/终局时清理玩家暂存，避免未来确认请求误领旧 patch。
     */
    public void clear(UUID playerId, long sessionId) {
        if (playerId != null) {
            slots.remove(new SessionKey(playerId, sessionId));
        }
    }

    public void clearAll() {
        slots.clear();
    }
}
