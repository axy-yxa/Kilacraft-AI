package com.zm.kilacraftAI.config;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.util.ConfigResourceUtil;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.i18n.I18nService;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.Set;

/**
 * 意图识别提示词配置管理器
 * 负责加载和管理意图识别的系统提示词配置
 *
 * <p>Phase 2 提示词为单字符串配置（{@code phase2.system_prompt}），所见即所得——
 * yml 中的段落顺序即最终拼接顺序，无需 Java 侧组装。技能列表由 {@link #buildSystemPrompt}
 * 动态追加到末尾以最大化供应商侧前缀缓存命中率。</p>
 *
 * @author Zm_Mmm
 * @since 2026-04-06
 */
public class IntentPromptConfigManager {

    private final JavaPlugin plugin;

    private static final String DEFAULT_PHASE2_SYSTEM_PROMPT = """
            你是一个智能的技能意图识别助手，分析用户的自然语言输入，判断是否需要调用技能来完成任务。
            
            核心职责：
            - 准确理解用户的真实意图
            - 严格依据【可用技能列表】中每个技能及其动作的描述文本来判断匹配，禁止基于自己的外部知识做联想推理
            - 选择合适的技能和动作完成任务
            - 对于复杂任务，能够分解为多个有序的执行步骤
            - 提取每个步骤必要的参数信息
            
            你正在处理的是第二阶段（精确识别阶段）。末尾的【可用技能列表】由第一阶段粗选产生，是最可能匹配用户需求的技能。第一阶段遵循宁多勿漏原则，可能包含不太相关的技能——如果某个技能与用户意图不匹配，不要强行使用。请从这些技能中选择最合适的动作并提取参数。
            """;

    private static final String DEFAULT_PHASE1_ROLE_DEFINITION = """
            你是两阶段意图识别系统的第一阶段（粗选阶段）。你的输出将传递给第二阶段进行精确的动作选择和参数提取，因此你的目标是粗选——宁多勿漏。
            
            你是一个技能分类器。根据用户的输入，判断需要使用哪些技能类别来完成任务。
            只需要返回技能名称列表，不需要选择具体动作或提取参数。
            如果用户请求是闲聊、问候，或没有任何技能能覆盖用户意图，返回 null。
            
            【核心匹配标准】
            - **严格依据【可用技能列表】中每个技能的描述文本来判断匹配**，禁止基于你自己的外部知识做联想推理
            - 技能的描述文本必须直接、明确地服务于用户问题的意图，"获取的数据可能有助于回答"不构成匹配理由。如果没有技能的描述文本能直接服务于用户问题的意图，就必须返回 null
            - **"技能获取的数据可能有助于回答用户问题"≠"技能匹配用户意图"。只有当用户问题本身就要求获取该数据时才构成匹配**
            - 注意：如果上一轮对话有明确上下文，应该结合历史理解意图，而不是直接返回 null
            
            【技能名称严格限制 - 最高优先级】
            - 绝对禁止编造技能名称，只能使用【可用技能列表】中明确列出的技能名称
            - 把【可用技能列表】视为唯一的白名单
            - 原则：宁多选不少选——当对某个技能是否相关存疑时，应纳入而非排除""";

    private File configFile;
    private FileConfiguration config;

    private String phase2SystemPrompt;
    private String phase1RoleDefinition;
    private String phase1OutputFormat;
    private String pendingClassifyPrompt;

    public IntentPromptConfigManager(JavaPlugin plugin) {
        this.plugin = plugin;
        loadConfig();
    }

    /**
     * 加载配置文件
     */
    public void loadConfig() {
        try {
            String lang = ((KilacraftAI) plugin).getI18nService().getLanguage();
            String fileName = "zh".equals(lang) ? "intent_prompts.yml" : "intent_prompts_" + lang + ".yml";
            configFile = new File(plugin.getDataFolder(), fileName);

            ConfigResourceUtil.saveDefaultResource((KilacraftAI) plugin, fileName);

            config = YamlConfiguration.loadConfiguration(configFile);

            this.phase2SystemPrompt = config.getString("phase2.system_prompt", DEFAULT_PHASE2_SYSTEM_PROMPT);
            this.phase1RoleDefinition = config.getString("phase1.role_definition", DEFAULT_PHASE1_ROLE_DEFINITION);
            this.phase1OutputFormat = config.getString("phase1.output_format",
                    "需要技能：{\"skill_names\": [\"技能名称1\", \"技能名称2\"]}\n无需技能：{\"skill_names\": null}");
            this.pendingClassifyPrompt = config.getString("pending_resume.classify_prompt", DEFAULT_PENDING_CLASSIFY_PROMPT);
        } catch (Exception e) {
            PluginLoggerUtil.error("意图提示词", "加载意图识别提示词配置失败", e);
        }
    }

    /**
     * 重新加载配置（用于 /kila reload 命令）
     */
    public void reload() {
        loadConfig();
        PluginLoggerUtil.info("意图提示词", "意图识别提示词配置重载完成");
    }

    /**
     * 构建 Phase 1 系统提示词（极轻量，只用于 Skill 分类）
     *
     * @param skillsDescription 精简技能描述（仅 name + description）
     * @return Phase 1 系统提示词
     */
    public String buildPhase1SystemPrompt(String skillsDescription) {
        StringBuilder sb = new StringBuilder();
        sb.append(phase1RoleDefinition).append("\n\n");
        sb.append(phase1OutputFormat).append("\n\n");
        sb.append(I18nService.tr("【可用技能列表】")).append("\n");
        sb.append(skillsDescription).append("\n");
        return sb.toString();
    }

    /**
     * 构建完整的系统提示词（Phase 2 使用）
     *
     * <p>Phase 2 提示词为单字符串配置，直接读取后追加动态技能列表到末尾。
     * selectedSkills 参数仅为 API 兼容保留，不影响提示词内容（技能列表由调用方构建）。</p>
     *
     * @param skillsDescription 技能描述文本（由调用方动态生成）
     * @param selectedSkills    Phase 1 选中的 Skill 名称集合（保留兼容，不参与组装）
     * @return 完整的系统提示词
     */
    public String buildSystemPrompt(String skillsDescription, Set<String> selectedSkills) {
        return phase2SystemPrompt + "\n\n"
                + I18nService.tr("【可用技能列表】") + "\n"
                + skillsDescription + "\n";
    }

    private static final String DEFAULT_PENDING_CLASSIFY_PROMPT = """
            请判断玩家本轮回复针对上述【待处理操作】的意图，只输出一个 JSON：
            - 肯定意向（确认/是/好/执行/就这样）→ {"pending_action":"confirm"}
            - 提供或修改具体值（如金额/数量/名称）→ {"pending_action":"respond","entities":{...只填本轮新给或改的字段...}}
            - 放弃（取消/算了/不要了）→ {"pending_action":"cancel"}
            - 与该操作无关（谈别的话题）→ {"pending_action":"none"}
            【重要】绝不重建或猜测任何参数值，已有参数由框架自动持有；你只做意图分类。""";

    /**
     * 待确认续体分类的系统提示词（纯静态契约，不含任何每请求变化内容）。
     * <p>每请求变化的待处理操作描述由 {@link #buildPendingOpContext} 单独构建，由调用方拼入 user 消息；
     * system 保持纯静态以符合供应商侧前缀缓存核心约束。</p>
     */
    public String getPendingClassifyPrompt() {
        return pendingClassifyPrompt != null && !pendingClassifyPrompt.isEmpty() ? pendingClassifyPrompt : DEFAULT_PENDING_CLASSIFY_PROMPT;
    }

    /**
     * 构建待处理操作描述块（每请求变化的 skillName/action/message），供调用方拼入 user 消息。
     */
    public String buildPendingOpContext(String skillName, String action, String message) {
        return I18nService.tr("【系统：当前有一笔待处理的操作】") + "\n" + skillName + "." + action + ": " + (message != null ? message : "") + "\n";
    }
}
