package com.zm.kilacraftAI.service.mod;

import org.bukkit.Server;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.permissions.PermissionAttachmentInfo;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Mod 面板命令执行器——命令输出重定向到 Mod 通道。
 *
 * <p>包装真实玩家：权限/身份方法全部委托（玩家有什么权限，面板就有什么权限）；
 * {@link #sendMessage} 实时转发为 COMMAND_OUTPUT（逐条推送不批量）。</p>
 *
 * <p><b>不实现 {@link org.bukkit.entity.Player}</b>——PluginsCommand 的 instanceof Player
 * 门禁为 false；plugins 子命令由 ModChannelHandler 入口显式拦截。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-10
 */
public class ModCommandSender implements CommandSender {

    private final Player player;
    private final Consumer<String> outputForwarder;

    public ModCommandSender(Player player, Consumer<String> outputForwarder) {
        this.player = player;
        this.outputForwarder = outputForwarder;
    }

    /**
     * 返回被包装的真实玩家（playerOf 的解包源）。
     */
    public Player getWrappedPlayer() {
        return player;
    }

    /**
     * 从 CommandSender 提取真实玩家（原生 Player 直接返回，本类解包）——命令处理器的
     * 玩家门禁复用，面板执行与玩家本人等价。
     */
    public static Player playerOf(CommandSender sender) {
        if (sender instanceof Player p) {
            return p;
        }
        if (sender instanceof ModCommandSender modSender) {
            return modSender.getWrappedPlayer();
        }
        return null;
    }

    @Override
    public void sendMessage(@NotNull String message) {
        outputForwarder.accept(message);
    }

    @Override
    public void sendMessage(@NotNull String[] messages) {
        for (String msg : messages) {
            outputForwarder.accept(msg);
        }
    }

    @Override
    public void sendMessage(@Nullable UUID sender, @NotNull String message) {
        sendMessage(message);
    }

    @Override
    public void sendMessage(@Nullable UUID sender, @NotNull String[] messages) {
        sendMessage(messages);
    }

    @NotNull
    @Override
    public String getName() {
        return player.getName();
    }

    @NotNull
    @Override
    public Server getServer() {
        return player.getServer();
    }

    @Override
    public boolean isPermissionSet(@NotNull String name) {
        return player.isPermissionSet(name);
    }

    @Override
    public boolean isPermissionSet(@NotNull Permission perm) {
        return player.isPermissionSet(perm);
    }

    @Override
    public boolean hasPermission(@NotNull String name) {
        return player.hasPermission(name);
    }

    @Override
    public boolean hasPermission(@NotNull Permission perm) {
        return player.hasPermission(perm);
    }

    @NotNull
    @Override
    public PermissionAttachment addAttachment(@NotNull Plugin plugin, @NotNull String name, boolean value) {
        return player.addAttachment(plugin, name, value);
    }

    @NotNull
    @Override
    public PermissionAttachment addAttachment(@NotNull Plugin plugin) {
        return player.addAttachment(plugin);
    }

    @Nullable
    @Override
    public PermissionAttachment addAttachment(@NotNull Plugin plugin, @NotNull String name, boolean value, int ticks) {
        return player.addAttachment(plugin, name, value, ticks);
    }

    @Nullable
    @Override
    public PermissionAttachment addAttachment(@NotNull Plugin plugin, int ticks) {
        return player.addAttachment(plugin, ticks);
    }

    @Override
    public void removeAttachment(@NotNull PermissionAttachment attachment) {
        player.removeAttachment(attachment);
    }

    @Override
    public void recalculatePermissions() {
        player.recalculatePermissions();
    }

    @NotNull
    @Override
    public Set<PermissionAttachmentInfo> getEffectivePermissions() {
        return player.getEffectivePermissions();
    }

    @Override
    public boolean isOp() {
        return player.isOp();
    }

    @Override
    public void setOp(boolean value) {
        player.setOp(value);
    }

    /**
     * 委托真实玩家——Spigot 基类的 sendMessage 全抛 UnsupportedOperationException，直接 new 不可用。
     */
    @NotNull
    @Override
    public Spigot spigot() {
        return player.spigot();
    }
}
