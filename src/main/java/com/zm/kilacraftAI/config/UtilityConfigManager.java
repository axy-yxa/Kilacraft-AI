package com.zm.kilacraftAI.config;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.util.ConfigResourceUtil;
import com.zm.kilacraftAI.common.util.LocalizedConfigUtil;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;

/**
 * 工具通知提示词配置管理器。配置段位于 behavior.yml 的 utility.prompts.* 下。
 *
 * <p>供 UtilitySkill 的 notify_player / broadcast_message action 读取独立 LLM 调用提示词。</p>
 *
 * @author Zm_Mmm
 * @since 2026-07-29
 */
public class UtilityConfigManager {

    private static final String CONFIG_FILE = "behavior.yml";

    private final KilacraftAI plugin;

    private volatile String notifySystemPrompt = "";
    private volatile String notifyUserPrompt = "";
    private volatile String broadcastSystemPrompt = "";
    private volatile String broadcastUserPrompt = "";

    public UtilityConfigManager(KilacraftAI plugin) {
        this.plugin = plugin;
        ConfigResourceUtil.saveDefaultResource(plugin, CONFIG_FILE);
    }

    public void loadConfig() {
        File configFile = new File(plugin.getDataFolder(), CONFIG_FILE);
        if (!configFile.exists()) {
            return;
        }
        FileConfiguration yaml = YamlConfiguration.loadConfiguration(configFile);

        this.notifySystemPrompt = LocalizedConfigUtil.getString(yaml, "utility.prompts.notify_system_prompt", "");
        this.notifyUserPrompt = LocalizedConfigUtil.getString(yaml, "utility.prompts.notify_user_prompt", "");
        this.broadcastSystemPrompt = LocalizedConfigUtil.getString(yaml, "utility.prompts.broadcast_system_prompt", "");
        this.broadcastUserPrompt = LocalizedConfigUtil.getString(yaml, "utility.prompts.broadcast_user_prompt", "");
    }

    public void reload() {
        ConfigResourceUtil.saveDefaultResource(plugin, CONFIG_FILE);
        loadConfig();
    }

    public String getNotifySystemPrompt() {
        return notifySystemPrompt;
    }

    public String getNotifyUserPrompt() {
        return notifyUserPrompt;
    }

    public String getBroadcastSystemPrompt() {
        return broadcastSystemPrompt;
    }

    public String getBroadcastUserPrompt() {
        return broadcastUserPrompt;
    }
}
