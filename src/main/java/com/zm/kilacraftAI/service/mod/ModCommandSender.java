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
 * Mod 面板命令执行器——命令输出的 stdout 重定向到 Mod 通道。
 *
 * <p>包装真实玩家：{@link #hasPermission} / {@link #isOp} / {@link #getName} 委托真实玩家，
 * 子命令内部的权限校验照常生效（玩家有什么权限，Mod 面板就有什么权限）。
 * {@link #sendMessage} **实时转发**为 {@code COMMAND_OUTPUT}（逐条推送，不收集不批量）。</p>
 *
 * <p><b>不实现 {@link org.bukkit.entity.Player}</b>——PluginsCommand 的 {@code instanceof Player}
 * 门禁为 false，但 Mod 入口在 {@link ModChannelHandler#handleCommandExec} 显式拦截 plugins 子命令。</p>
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

    public UUID getPlayerId() {
        return player.getUniqueId();
    }

    /**
     * 返回被包装的真实玩家——供命令处理器识别"Mod 面板=玩家的扩展 UI"，
     * 与 {@code instanceof Player} 门禁互补（面板不实现 Player 接口，但持有真实玩家）。
     */
    public Player getWrappedPlayer() {
        return player;
    }

    /**
     * 从 CommandSender 提取真实玩家：原生 Player 直接返回；ModCommandSender 解包。
     * 供命令处理器的 Player 门禁复用——Mod 面板执行命令与玩家本人等价。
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

    @NotNull
    @Override
    public Spigot spigot() {
        return new Spigot();
    }
}
