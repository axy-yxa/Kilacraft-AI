package com.zm.kilacraftAI.config;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.util.ConfigResourceUtil;
import com.zm.kilacraftAI.common.util.LocalizedConfigUtil;
import com.zm.kilacraftAI.llm.LLMCompatibilityResolver;
import lombok.Getter;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;

/**
 * LLM 与 Agent 配置管理器
 *
 * <p>管理独立的 llm.yml 配置文件，支持热重载。</p>
 *
 * @author Zm_Mmm
 * @since 2026-05-07
 */
public class LLMConfigManager {

    private static final String CONFIG_FILE = "llm.yml";

    private final KilacraftAI plugin;
    private File configFile;

    // LLM 基础配置（volatile：主线程 reload 写入 → IO 线程通过 GenericLLMProvider 缓存间接读取，
    // 虽当前无一 IO 线程直读此字段，但加 volatile 消除"配置变更后 IO 线程读到 CPU 缓存过期值"的理论风险）
    @Getter
    private volatile String apiUrl;
    @Getter
    private volatile String apiKey;
    @Getter
    private volatile String model;
    @Getter
    private volatile double temperature;
    @Getter
    private volatile int maxTokens;
    @Getter
    private volatile String systemPrompt;

    // 深度思考（玩家 Mod UI 开关开放的前提——服主确认模型与 max_tokens 预算支持后开启）
    @Getter
    private volatile boolean deepThinkingEnabled;

    // Agent 配置
    @Getter
    private volatile boolean agentEnabled;
    @Getter
    private volatile boolean agentEnableChatListener;
    @Getter
    private volatile boolean agentEnableCommand;
    @Getter
    private volatile int agentIntentHistoryCount;
    @Getter
    private volatile int agentAnalysisHistoryCount;
    @Getter
    private volatile String agentSystemPrompt;
    @Getter
    private volatile String verdictPrompt;

    // ReAct-Batch 闭环配置
    @Getter
    private volatile int reactBatchMaxRounds;
    @Getter
    private volatile int reactBatchTimeoutSeconds;

    // 全局预算/熔断：正常使用绝对达不到，仅防 runaway。≤0 禁用治理。
    @Getter
    private volatile int budgetPerPlayerPerHour;

    public LLMConfigManager(KilacraftAI plugin) {
        this.plugin = plugin;
        ConfigResourceUtil.saveDefaultResource(plugin, CONFIG_FILE);
    }

    public void loadConfig() {
        this.configFile = new File(plugin.getDataFolder(), CONFIG_FILE);
        if (!configFile.exists()) {
            return;
        }

        FileConfiguration yaml = YamlConfiguration.loadConfiguration(configFile);

        // LLM 基础配置
        LLMCompatibilityResolver.ResolvedApiUrl resolvedUrl = LLMCompatibilityResolver.resolveApiUrlDetailed(yaml.getString("llm.api_url", "https://api.deepseek.com/v1/chat/completions"));
        this.apiUrl = resolvedUrl.url();
        LLMCompatibilityResolver.warnIfUnsupportedProtocol("llm", resolvedUrl);
        this.apiKey = yaml.getString("llm.api_key", "");
        this.model = LLMCompatibilityResolver.resolveModel(yaml.getString("llm.model", "deepseek-flash"));
        this.temperature = yaml.getDouble("llm.temperature", 0.7);
        this.maxTokens = yaml.getInt("llm.max_tokens", 600);
        this.deepThinkingEnabled = yaml.getBoolean("llm.deep_thinking_enabled", false);
        this.systemPrompt = LocalizedConfigUtil.getString(yaml, "llm.system_prompt", "");

        // Agent 配置
        this.agentEnabled = yaml.getBoolean("agent.enabled", true);
        this.agentEnableChatListener = yaml.getBoolean("agent.enable_chat_listener", true);
        this.agentEnableCommand = yaml.getBoolean("agent.enable_command", true);
        this.agentIntentHistoryCount = yaml.getInt("agent.intent_history_count", 7);
        this.agentAnalysisHistoryCount = yaml.getInt("agent.analysis_history_count", 3);
        this.agentSystemPrompt = LocalizedConfigUtil.getString(yaml, "agent.prompts.system_prompt", "");
        this.verdictPrompt = LocalizedConfigUtil.getString(yaml, "agent.prompts.verdict_prompt", "");
        this.reactBatchMaxRounds = Math.max(1, yaml.getInt("agent.react_batch.max_rounds", 3));
        this.reactBatchTimeoutSeconds = Math.max(1, yaml.getInt("agent.react_batch.timeout_seconds", 240));

        // 全局预算/熔断。默认 200：正常使用绝对达不到，仅防 runaway。
        this.budgetPerPlayerPerHour = yaml.getInt("llm.budget_per_player_per_hour", 200);
    }

    /**
     * 热重载配置
     */
    public void reload() {
        this.configFile = new File(plugin.getDataFolder(), CONFIG_FILE);
        loadConfig();
    }

    /**
     * 检查 API Key 是否已配置（非默认占位符）
     */
    public boolean isApiKeyConfigured() {
        return apiKey != null && !apiKey.isEmpty() && !"your-api-key".equals(apiKey);
    }
}
