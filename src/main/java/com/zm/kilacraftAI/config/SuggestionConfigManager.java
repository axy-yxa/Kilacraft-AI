package com.zm.kilacraftAI.config;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.enums.OutputScenarioEnum;
import com.zm.kilacraftAI.common.util.ConfigResourceUtil;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.i18n.I18nService;
import lombok.Getter;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * 对话推荐系统配置管理器。配置段位于 behavior.yml 的 suggestion.* 下。
 *
 * @author Zm_Mmm
 * @since 2026-07-27
 */
public class SuggestionConfigManager {

    private static final String CONFIG_FILE = "behavior.yml";

    private final KilacraftAI plugin;

    @Getter
    private volatile boolean enabled = true;
    @Getter
    private volatile int maxSuggestions = 2;
    @Getter
    private volatile int timeoutSeconds = 15;
    /**
     * 不生成推荐的输出场景名集合（OutputScenarioEnum.name()）。
     */
    private volatile Set<String> excludeScenarios = Set.of();
    /**
     * 从技能摘要中排除的 skill 名集合（存 skill.getName() 值；黑名单模式，新增 skill 自动纳入）。
     */
    private volatile Set<String> excludeSkills = Set.of();

    private volatile String displayTitle = "";
    private volatile String displaySeparator = "";
    private volatile String displayClickHint = "";
    private volatile String displayTitleEn = "";
    private volatile String displaySeparatorEn = "";
    private volatile String displayClickHintEn = "";

    private volatile String systemPrompt = "";
    private volatile String systemPromptEn = "";
    private volatile String userPromptTemplate = "";
    private volatile String userPromptTemplateEn = "";

    public SuggestionConfigManager(KilacraftAI plugin) {
        this.plugin = plugin;
        ConfigResourceUtil.saveDefaultResource(plugin, CONFIG_FILE);
    }

    public void loadConfig() {
        File configFile = new File(plugin.getDataFolder(), CONFIG_FILE);
        if (!configFile.exists()) {
            PluginLoggerUtil.warn("对话推荐", I18nService.tr("配置文件不存在: {}", CONFIG_FILE));
            return;
        }
        FileConfiguration yaml = YamlConfiguration.loadConfiguration(configFile);

        this.enabled = yaml.getBoolean("suggestion.enabled", true);
        // max_suggestions 钳位 1~5，防配置越界
        int max = yaml.getInt("suggestion.max_suggestions", 2);
        this.maxSuggestions = Math.max(1, Math.min(5, max));
        this.timeoutSeconds = Math.max(1, yaml.getInt("suggestion.timeout_seconds", 15));

        this.excludeScenarios = new HashSet<>(yaml.getStringList("suggestion.exclude_scenarios"));
        this.excludeSkills = new HashSet<>(yaml.getStringList("suggestion.exclude_skills"));

        this.displayTitle = yaml.getString("suggestion.display.title", "§7继续问：");
        this.displaySeparator = yaml.getString("suggestion.display.separator", "§7 | ");
        this.displayClickHint = yaml.getString("suggestion.display.click_hint", "点击发送此问题");
        this.displayTitleEn = yaml.getString("suggestion.display.title_en", "§7Ask more:");
        this.displaySeparatorEn = yaml.getString("suggestion.display.separator_en", "§7 | ");
        this.displayClickHintEn = yaml.getString("suggestion.display.click_hint_en", "Click to send this question");

        this.systemPrompt = yaml.getString("suggestion.prompts.system_prompt", "");
        this.systemPromptEn = yaml.getString("suggestion.prompts.system_prompt_en", "");
        this.userPromptTemplate = yaml.getString("suggestion.prompts.user_prompt_template", "");
        this.userPromptTemplateEn = yaml.getString("suggestion.prompts.user_prompt_template_en", "");

        PluginLoggerUtil.info("对话推荐", I18nService.tr("配置加载完成"));
    }

    public void reload() {
        ConfigResourceUtil.saveDefaultResource(plugin, CONFIG_FILE);
        loadConfig();
    }

    public boolean isScenarioEnabled(OutputScenarioEnum scenario) {
        return !excludeScenarios.contains(scenario.name());
    }

    public Set<String> getExcludeSkills() {
        return Collections.unmodifiableSet(excludeSkills);
    }

    public String getDisplayTitle() {
        return I18nService.isZh() ? displayTitle : displayTitleEn;
    }

    public String getDisplaySeparator() {
        return I18nService.isZh() ? displaySeparator : displaySeparatorEn;
    }

    public String getDisplayClickHint() {
        return I18nService.isZh() ? displayClickHint : displayClickHintEn;
    }

    public String getLocalizedSystemPrompt() {
        String prompt = I18nService.isZh() ? systemPrompt : systemPromptEn;
        return prompt == null || prompt.isBlank() ? (I18nService.isZh() ? DEFAULT_SYSTEM_PROMPT : DEFAULT_SYSTEM_PROMPT_EN) : prompt;
    }

    public String getLocalizedUserPromptTemplate() {
        String prompt = I18nService.isZh() ? userPromptTemplate : userPromptTemplateEn;
        return prompt == null || prompt.isBlank() ? (I18nService.isZh() ? DEFAULT_USER_PROMPT_TEMPLATE : DEFAULT_USER_PROMPT_TEMPLATE_EN) : prompt;
    }

    /**
     * 兜底默认提示词：behavior.yml 的对应键为空或缺失时使用。
     * 必须与出厂 behavior.yml 的 suggestion.prompts 保持一致（DefaultConfigFilesTest 校验同步）。
     */
    static final String DEFAULT_SYSTEM_PROMPT = """
            你是一个Minecraft服务器AI助手，刚刚回复了玩家的一条消息。现在要决定：这一轮要不要给玩家推荐几个接下来可以问的问题。

            【先判断，再输出】
            第一步，回答：刚才这轮对话里，有没有一个玩家正在聊的、可以往下走的话题？
            - 有：玩家在问某个具体的东西（怎么做一个东西、某个话题的细节、某个操作的下一步），话题有可以自然延伸的方向
            - 没有：寒暄、打招呼、闲聊没有落到具体话题、玩家在反复问同一件事、玩家查的只是自己当下的一个状态（姿势、坐标、时间这类问完就结束、没有下文的东西）
            - 注意：「查一个外部信息」（行情、新闻、攻略）不算孤立事实——这类话题往往能往下延伸

            第二步：
            - 第一步答"没有"：输出 NONE，不要推荐任何内容
            - 第一步答"有"：推荐最多 {count} 条玩家下一步值得问的问题或值得做的操作

            【推荐什么】
            顺着玩家正在聊的话题往前走一步的——玩家问"怎么去末地"，推荐"末地传送门怎么搭"。不是猜他下一句会说什么：他自己想得到的（查自己的另一个状态、问时间）不用你提醒。

            【硬性规则】
            - 玩家在历史中问过或说过的内容，不推荐
            - 让AI执行的操作（查询、设置、监听、购买等）必须在下方【系统能力】里存在
            - 每条简短（不超过20字）、自然、像玩家会说的话；每行只写内容本身，不加编号或符号前缀

            【系统能力】
            {available_skills}
            """;

    static final String DEFAULT_SYSTEM_PROMPT_EN = """
            You are a Minecraft server AI assistant who just responded to a player. Decide whether to offer the player a few questions to ask next.

            [Judge first, then output]
            Step 1 — answer: does this exchange contain a topic the player is actively on, with somewhere to go?
            - Yes: the player is asking about something specific (how to make a thing, details of a subject, the next step of an operation) and the topic has a natural direction to extend
            - No: greetings, chit-chat that never lands on a concrete topic, the player repeating the same question, or the player merely checking one of their own current states (pose, coordinates, the time — things that end once answered and lead nowhere)
            - Note: looking up external information (prices, news, guides) is NOT an isolated fact — such topics usually can be taken further

            Step 2:
            - Step 1 answered "No": output NONE. Do not recommend anything.
            - Step 1 answered "Yes": recommend up to {count} questions worth asking or operations worth doing next

            [What to recommend]
            One step further along the topic the player is already on — if they asked "how do I get to the End", recommend "how do I build an End portal". This is not guessing their next sentence: whatever they would think of on their own (another of their own states, the time) needs no reminder.

            [Hard rules]
            - Never recommend anything the player has already asked or said in the history
            - Any operation for the AI to perform (query, set, monitor, buy, etc.) must exist in the [System capabilities] list below
            - Keep each line short (max 12 words), natural, like something a player would say; output only the content itself per line, no numbering or list markers

            [System capabilities]
            {available_skills}
            """;

    static final String DEFAULT_USER_PROMPT_TEMPLATE = """
            对话历史如上。
            第一步：这轮对话有没有可以往下走的话题？先回答 有 或 没有，并一句话说明理由。
            第二步：有话题就每行一条给出推荐；没有就只输出 NONE。
            """;

    static final String DEFAULT_USER_PROMPT_TEMPLATE_EN = """
            The conversation history is above.
            Step 1: is there a topic in this exchange that can be taken further? Answer Yes or No first, with a one-sentence reason.
            Step 2: if Yes, give one recommendation per line; if No, output only NONE.
            """;
}
