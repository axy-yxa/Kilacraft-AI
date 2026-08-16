package com.zm.kilacraftAI.service.mod;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * 玩家级 Mod 选项状态（per-player，内存态）。
 *
 * <p>存储玩家在 Mod UI 上设置的开关状态：联网搜索开关（供
 * {@code SkillManager.getAvailableSkills} 过滤 websearch skill 候选用）与
 * 深度思考开关（供 LLM 请求注入思考参数用）。玩家退服即清理。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-09
 */
public class PlayerOptionManager {

    private final ConcurrentMap<UUID, Boolean> webSearchOptions = new ConcurrentHashMap<>();
    private final ConcurrentMap<UUID, Boolean> deepThinkingOptions = new ConcurrentHashMap<>();

    /**
     * 玩家的联网搜索开关是否开启。
     *
     * <p>默认 false（未设置即视为关闭）——与服主级能力位是 AND 关系：
     * 只有服主开放（{@link ModConnectionManager#capabilities} webSearch=true）
     * 且玩家开启时，websearch skill 才进意图识别候选。</p>
     *
     * @param playerId 玩家 UUID
     * @return true 表示玩家已开启联网搜索
     */
    public boolean isWebSearchEnabled(UUID playerId) {
        return webSearchOptions.getOrDefault(playerId, false);
    }

    /**
     * 设置玩家的联网搜索开关（Mod UI 上玩家操作时调用）。
     */
    public void setWebSearch(UUID playerId, boolean enabled) {
        webSearchOptions.put(playerId, enabled);
    }

    /**
     * 玩家的深度思考开关是否开启（默认 false——未设置视为关闭）。
     */
    public boolean isDeepThinkingEnabled(UUID playerId) {
        return deepThinkingOptions.getOrDefault(playerId, false);
    }

    /**
     * 设置玩家的深度思考开关（Mod UI 上玩家操作时调用）。
     */
    public void setDeepThinking(UUID playerId, boolean enabled) {
        deepThinkingOptions.put(playerId, enabled);
    }

    /**
     * 清理玩家状态（退服调用）。
     */
    public void clear(UUID playerId) {
        webSearchOptions.remove(playerId);
        deepThinkingOptions.remove(playerId);
    }

    /**
     * 清理全部状态（onDisable 调用）。
     */
    public void cleanup() {
        webSearchOptions.clear();
        deepThinkingOptions.clear();
    }
}
