package com.zm.kilacraftAI.service.mod;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.compat.folia.FoliaCompat;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * Mod 通道事件监听器。
 *
 * <p>玩家进服时延迟发起握手（发 HELLO），超时未回 ACK 视为未装 Mod；
 * 玩家退服时清理连接状态与选项状态。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-09
 */
public class ModListener implements Listener {

    private final KilacraftAI plugin;
    private final ModChannelHandler channelHandler;
    private final ModConnectionManager connectionManager;
    private final PlayerOptionManager optionManager;

    public ModListener(KilacraftAI plugin, ModChannelHandler channelHandler, ModConnectionManager connectionManager, PlayerOptionManager optionManager) {
        this.plugin = plugin;
        this.channelHandler = channelHandler;
        this.connectionManager = connectionManager;
        this.optionManager = optionManager;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        // 进服后稍延迟发 HELLO（等客户端 Mod 完成通道注册）
        FoliaCompat.runTaskLater(plugin, () -> {
            if (event.getPlayer().isOnline()) {
                channelHandler.sendHello(event.getPlayer());
                // 握手超时检查：约 6 秒后仍未收到 ACK 视为未装 Mod（功能上无需动作——isModReady 默认 false 已降级）
                FoliaCompat.runTaskLater(plugin, () -> {
                    if (event.getPlayer().isOnline() && !connectionManager.isModReady(event.getPlayer().getUniqueId())) {
                        PluginLoggerUtil.debug("Mod通道", "玩家 {} 握手超时，判定为未安装 Mod", event.getPlayer().getName());
                    }
                }, ModProtocol.HANDSHAKE_TIMEOUT_TICKS);
            }
        }, 20L);
        PluginLoggerUtil.debug("Mod通道", "玩家 {} 进服，已调度握手", event.getPlayer().getName());
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        connectionManager.markOffline(event.getPlayer().getUniqueId());
        optionManager.clear(event.getPlayer().getUniqueId());
        channelHandler.cleanupPlayer(event.getPlayer().getUniqueId());
    }
}
