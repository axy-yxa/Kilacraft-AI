package com.zm.kilacraftAI.service.mod;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.llm.DeepSeekServerTools;
import com.zm.kilacraftAI.llm.GenericLLMProvider;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * 客户端 Mod 连接状态管理器。
 *
 * <p>记录每个在线玩家是否安装了 Mod 且握手成功（{@link #isModReady}），
 * 供输出分流层判断走 Mod 通道还是原生载体。状态为内存态，玩家退服即清理。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-09
 */
public class ModConnectionManager {

    private final KilacraftAI plugin;
    private final ConcurrentMap<UUID, Boolean> readyPlayers = new ConcurrentHashMap<>();

    public ModConnectionManager(KilacraftAI plugin) {
        this.plugin = plugin;
    }

    /**
     * 是否已安装 Mod 且握手成功——输出分流的唯一判断点。
     */
    public boolean isModReady(UUID playerId) {
        return readyPlayers.getOrDefault(playerId, false);
    }

    /**
     * 标记玩家握手成功（收到 HELLO_ACK）。
     */
    public void markReady(UUID playerId, String modVersion, int protoVersion) {
        readyPlayers.put(playerId, true);
        PluginLoggerUtil.info("Mod通道", "玩家 {} 握手成功（mod={}, proto={}），启用 Mod 通道", playerId, modVersion, protoVersion);
    }

    /**
     * 标记玩家离线/退服，清理连接状态。
     */
    public void markOffline(UUID playerId) {
        readyPlayers.remove(playerId);
    }

    /**
     * 计算当前服务端能力位（HELLO 下发用）：webSearch = web.yml search.enabled 且有供应商
     * 已配置 key，或对话模型自带原生联网搜索且端点已确认支持（两者任一可用即算开放）；
     * deepThinking = llm.yml 总开关；shareEnabled = config.yml share_enabled（刷书防护）。
     *
     * <p>只认「已确认支持」：握手时探测还没出结论的话这一位先为 false，玩家仍可在面板里手动打开开关。</p>
     */
    public Capabilities capabilities() {
        boolean webSearch = plugin.getWebConfigManager() != null && plugin.getWebConfigManager().isSearchEnabled() && plugin.getWebConfigManager().hasAnyProviderConfigured();
        webSearch = webSearch || nativeWebSearchSupported();
        boolean deepThinking = plugin.getConfigManager().isDeepThinkingEnabled();
        return new Capabilities(webSearch, deepThinking, plugin.getConfigManager().isShareEnabled());
    }

    /**
     * 能力位快照（握手下发用）。
     */
    public record Capabilities(boolean webSearch, boolean deepThinking, boolean shareEnabled) {
    }

    /**
     * 清理全部状态（onDisable 调用）。
     */
    public void cleanup() {
        readyPlayers.clear();
    }

    /**
     * 获取所有已握手就绪的玩家 UUID（reload 重发 HELLO 用）。
     */
    public Set<UUID> getReadyPlayerIds() {
        return new HashSet<>(readyPlayers.keySet());
    }

    /**
     * 当前对话模型是否自带可用的原生联网搜索。
     */
    private boolean nativeWebSearchSupported() {
        return plugin.getLlmManager() != null
                && plugin.getLlmManager().getCurrentProvider() instanceof GenericLLMProvider generic
                && generic.nativeSearchStatus().state() == DeepSeekServerTools.State.SUPPORTED;
    }
}
