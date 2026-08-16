package com.zm.kilacraftAI.service.mod;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.i18n.I18nService;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Supplier;

/**
 * 管理员配置面板的白名单配置项注册表。
 *
 * <p>只暴露"AI 行为"高频调整项，不做全量配置编辑器。每项定义：
 * key（协议标识）/ 类型（boolean/int）/ 范围钳制 / 描述（language.yml 的 config.descriptions.* key）/
 * 读取器（当前值）/ 写回器（改 yml 键 + 触发对应管理器 reload）。</p>
 *
 * <p>写回遵循"白名单键写回 + 对应管理器 reload"，不整体 /kila reload（太重）。
 * config.yml 走 {@code plugin.getConfig()}；web.yml/behavior.yml 自行 load→set→save
 * （behavior.yml 被 4 个 Manager 共用，整体读写防丢键）。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-10
 */
public final class ModConfigRegistry {

    private final KilacraftAI plugin;
    private final List<ConfigEntry> entries = new ArrayList<>();

    public ModConfigRegistry(KilacraftAI plugin) {
        this.plugin = plugin;
        registerDefaults();
    }

    public List<ConfigEntry> entries() {
        return entries;
    }

    /**
     * 按 key 查找配置项。
     */
    public ConfigEntry find(String key) {
        for (ConfigEntry e : entries) {
            if (e.key().equals(key)) return e;
        }
        return null;
    }

    private void registerDefaults() {
        // 冷却秒数（settings.cooldown_seconds，int 0-300）
        register("cooldown_seconds", "int", 0, 300, () -> String.valueOf(plugin.getConfigManager().getCooldownSeconds()), (val, cfg) -> writeMainConfig("settings.cooldown_seconds", Integer.parseInt(val)));
        // 历史轮数（settings.max_history，int 0-100）
        register("max_history", "int", 0, 100, () -> String.valueOf(plugin.getConfigManager().getMaxHistory()), (val, cfg) -> {
            int rounds = Integer.parseInt(val);
            if (!writeMainConfig("settings.max_history", rounds)) return false;
            // 即时生效：推给内存历史容器与持久化服务（与 ReloadCommand 同款生效方式）
            plugin.getConversationManager().setMaxHistoryRounds(rounds);
            if (plugin.getPersistenceService() != null) {
                plugin.getPersistenceService().refreshMaxHistory(rounds);
            }
            return true;
        });
        // 公屏回复（settings.public_reply，boolean）
        register("public_reply", "boolean", 0, 1, () -> String.valueOf(plugin.getConfigManager().isPublicReply()), (val, cfg) -> writeMainConfig("settings.public_reply", Boolean.parseBoolean(val)));
        // 关键词触发（settings.enable_trigger，boolean）
        register("enable_trigger", "boolean", 0, 1, () -> String.valueOf(plugin.getConfigManager().isEnableTrigger()), (val, cfg) -> writeMainConfig("settings.enable_trigger", Boolean.parseBoolean(val)));
        // 联网搜索（web.yml search.enabled，boolean）
        register("web_search", "boolean", 0, 1, () -> String.valueOf(plugin.getWebConfigManager() != null && plugin.getWebConfigManager().isSearchEnabled()), (val, cfg) -> {
            boolean ok = writeYamlSetting("web.yml", "search.enabled", Boolean.parseBoolean(val));
            if (!ok) return false;
            if (plugin.getWebConfigManager() != null) {
                plugin.getWebConfigManager().reload();
            }
            plugin.getModChannelHandler().resendHelloToAllReady();
            return true;
        });
        // 对话推荐（behavior.yml suggestion.enabled，boolean）
        register("suggestion", "boolean", 0, 1, () -> String.valueOf(plugin.getSuggestionManager() != null && plugin.getSuggestionConfigManager() != null && plugin.getSuggestionConfigManager().isEnabled()), (val, cfg) -> {
            boolean ok = writeYamlSetting("behavior.yml", "suggestion.enabled", Boolean.parseBoolean(val));
            if (!ok) return false;
            if (plugin.getSuggestionConfigManager() != null) {
                plugin.getSuggestionConfigManager().reload();
            }
            return true;
        });
    }

    /**
     * 写回主配置（config.yml）并刷新内存字段。
     * 刷新方式：重新 loadConfig——它会重读磁盘 + 刷新全部 ConfigManager 字段与子管理器，
     * 保证面板写回与 /kila reload 语义一致（改配置即生效）。
     *
     * @return true 表示写盘成功
     */
    private boolean writeMainConfig(String key, Object value) {
        plugin.getConfig().set(key, value);
        try {
            plugin.saveConfig();
        } catch (Exception e) {
            PluginLoggerUtil.warn("Mod通道", I18nService.tr("写入 config.yml 失败: {}", e.getMessage()));
            return false;
        }
        plugin.getConfigManager().loadConfig();
        return true;
    }

    /**
     * 写回独立 yml（web.yml/behavior.yml）。
     * 文件缺失或写盘失败返回 false（调用方据此报错，不做假成功）。
     */
    private boolean writeYamlSetting(String fileName, String path, Object value) {
        File file = new File(plugin.getDataFolder(), fileName);
        if (!file.exists()) {
            PluginLoggerUtil.warn("Mod通道", I18nService.tr("配置文件 {} 不存在，无法写回", fileName));
            return false;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        yaml.set(path, value);
        try {
            yaml.save(file);
            return true;
        } catch (java.io.IOException e) {
            PluginLoggerUtil.warn("Mod通道", I18nService.tr("写入 {} 失败: {}", fileName, e.getMessage()));
            return false;
        }
    }

    private void register(String key, String type, int min, int max, Supplier<String> reader, BiFunction<String, ConfigEntry, Boolean> writer) {
        entries.add(new ConfigEntry(key, type, min, max, reader, writer));
    }

    /**
     * 配置项定义。
     */
    public record ConfigEntry(String key, String type, int min, int max, Supplier<String> reader,
                              BiFunction<String, ConfigEntry, Boolean> writer) {
        /**
         * 读取当前值。
         */
        public String currentValue() {
            try {
                return reader.get();
            } catch (Exception e) {
                PluginLoggerUtil.warn("Mod通道", "读取配置项 {} 失败: {}", key, e.getMessage());
                return "";
            }
        }

        /**
         * 校验并写回（类型 + 范围钳制 + 写盘成功判定）。
         *
         * @return null 表示校验通过且写盘成功；否则返回错误原因
         */
        public String apply(String value) {
            if ("boolean".equals(type)) {
                if (!"true".equalsIgnoreCase(value) && !"false".equalsIgnoreCase(value)) {
                    return "invalid_boolean";
                }
                return writer.apply(value, this) ? null : "write_failed";
            }
            // int
            try {
                int parsed = Integer.parseInt(value.trim());
                if (parsed < min || parsed > max) {
                    return "out_of_range";
                }
                return writer.apply(String.valueOf(parsed), this) ? null : "write_failed";
            } catch (NumberFormatException e) {
                return "invalid_number";
            }
        }
    }
}
