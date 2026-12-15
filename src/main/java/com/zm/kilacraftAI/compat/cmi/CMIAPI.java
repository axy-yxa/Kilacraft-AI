package com.zm.kilacraftAI.compat.cmi;

import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.i18n.I18nService;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * CMI 插件 API 调用工具类
 *
 * <p>封装 CMI 插件的真实 API 调用，仅提供只读查询方法。</p>
 * <p>传送类操作通过 Bukkit.dispatchCommand() 调用 CMI 命令实现，不在此类中封装。</p>
 * <p>CMI 未发布公共 Maven 构件，故全部调用经反射完成：插件缺失、类缺失或 API 签名变动时
 * 返回空结果，不影响其余功能。</p>
 *
 * @author Zm_Mmm
 * @since 2026-03-27
 */
public final class CMIAPI {

    private static final String CMI_CLASS = "com.Zrips.CMI.CMI";
    private static final String LOG_PREFIX = "CMI集成";

    private CMIAPI() {
    }

    /**
     * 检查 CMI 是否已安装
     *
     * @return true=已安装，false=未安装
     */
    public static boolean isAvailable() {
        return Bukkit.getPluginManager().getPlugin("CMI") != null;
    }

    /**
     * 获取 CMI 主实例，不可用时返回 null
     */
    private static Object getCMI() {
        try {
            return Class.forName(CMI_CLASS).getMethod("getInstance").invoke(null);
        } catch (ReflectiveOperationException | LinkageError e) {
            PluginLoggerUtil.debug(LOG_PREFIX, I18nService.tr("CMI API 调用失败: {}", "getInstance"), e);
            return null;
        }
    }

    /**
     * 获取 CMIUser 实例，不可用时返回 null
     */
    private static Object getUser(Player player) {
        if (!isAvailable() || player == null) return null;
        return call(call(getCMI(), "getPlayerManager"), "getUser", player);
    }

    /**
     * 按「方法名 + 参数个数」反射调用，屏蔽 CMI 各版本的方法签名差异
     *
     * @return 调用结果，方法不存在或调用异常时返回 null
     */
    private static Object call(Object target, String name, Object... args) {
        if (target == null) return null;
        for (Method method : target.getClass().getMethods()) {
            if (!method.getName().equals(name) || method.getParameterCount() != args.length) continue;
            try {
                return method.invoke(target, args);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                PluginLoggerUtil.debug(LOG_PREFIX, I18nService.tr("CMI API 调用失败: {}", name), e);
                return null;
            }
        }
        return null;
    }

    /**
     * 把 CmiHome / CmiWarp 之类的容器对象摊平为 name、world、x、y、z
     */
    private static Map<String, Object> toLocationInfo(String name, Object entry) {
        Map<String, Object> info = new HashMap<>();
        info.put("name", name);
        if (entry != null) {
            Object loc = call(entry, "getLoc");
            if (loc instanceof Location location) {
                info.put("world", location.getWorld() != null ? location.getWorld().getName() : "unknown");
                info.put("x", location.getBlockX());
                info.put("y", location.getBlockY());
                info.put("z", location.getBlockZ());
            }
        }
        return info;
    }

    /**
     * 查询玩家的家列表
     *
     * @param player 玩家
     * @return 家列表信息，每个家包含 name、world、x、y、z
     */
    public static List<Map<String, Object>> getHomes(Player player) {
        Object homes = call(getUser(player), "getHomes");
        if (!(homes instanceof Map<?, ?> homeMap) || homeMap.isEmpty()) return new ArrayList<>();

        List<Map<String, Object>> result = new ArrayList<>();
        for (Map.Entry<?, ?> entry : homeMap.entrySet()) {
            result.add(toLocationInfo(String.valueOf(entry.getKey()), entry.getValue()));
        }
        return result;
    }

    /**
     * 查询公共地标列表
     *
     * @return 地标列表信息，每个地标包含 name、world、x、y、z
     */
    public static List<Map<String, Object>> getWarps() {
        if (!isAvailable()) return new ArrayList<>();

        Object warps = call(call(getCMI(), "getWarpManager"), "getWarps");
        if (!(warps instanceof Map<?, ?> warpMap) || warpMap.isEmpty()) return new ArrayList<>();

        List<Map<String, Object>> result = new ArrayList<>();
        for (Map.Entry<?, ?> entry : warpMap.entrySet()) {
            result.add(toLocationInfo(String.valueOf(entry.getKey()), entry.getValue()));
        }
        return result;
    }

    /**
     * 查询 CMI 玩家增强信息
     *
     * @param player 玩家
     * @return 玩家信息 Map
     */
    public static Map<String, Object> getPlayerInfo(Player player) {
        Object user = getUser(player);
        if (user == null) return null;

        String name = asString(call(user, "getName"), player.getName());
        Map<String, Object> info = new HashMap<>();
        info.put("name", name);
        info.put("display_name", asString(call(user, "getDisplayName"), name));
        info.put("afk", asBoolean(call(user, "isAfk")));
        info.put("vanished", asBoolean(call(user, "isVanished")));
        info.put("fly", asBoolean(call(user, "isFlying")));
        info.put("game_mode", player.getGameMode().toString());

        // 游戏时长（总在线时间，单位：毫秒）——结构化数据，可读格式由调用方在 message 层拼装
        info.put("playtime_ms", asLong(call(user, "getTotalPlayTime")));

        return info;
    }

    /**
     * 查询可用套装列表
     *
     * @return 套装名称列表
     */
    public static List<String> getKitNames() {
        if (!isAvailable()) return new ArrayList<>();

        Object kitMap = call(call(getCMI(), "getKitsManager"), "getKitMap");
        if (!(kitMap instanceof Map<?, ?> kits) || kits.isEmpty()) return new ArrayList<>();

        List<String> names = new ArrayList<>();
        for (Object key : kits.keySet()) {
            names.add(String.valueOf(key));
        }
        return names;
    }

    /**
     * 查询在线玩家列表（CMI 增强版，含 AFK/隐身状态）
     *
     * @return 玩家信息列表
     */
    public static List<Map<String, Object>> getOnlinePlayersInfo() {
        if (!isAvailable()) return new ArrayList<>();

        List<Map<String, Object>> result = new ArrayList<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            Object user = getUser(player);
            Map<String, Object> playerInfo = new HashMap<>();
            playerInfo.put("name", player.getName());
            playerInfo.put("afk", asBoolean(call(user, "isAfk")));
            playerInfo.put("vanished", asBoolean(call(user, "isVanished")));
            result.add(playerInfo);
        }
        return result;
    }

    private static String asString(Object value, String fallback) {
        return value instanceof String s && !s.isEmpty() ? s : fallback;
    }

    private static boolean asBoolean(Object value) {
        return value instanceof Boolean b && b;
    }

    private static long asLong(Object value) {
        return value instanceof Number n ? n.longValue() : 0L;
    }
}