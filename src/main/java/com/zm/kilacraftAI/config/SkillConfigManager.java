package com.zm.kilacraftAI.config;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.util.ConfigResourceUtil;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.i18n.I18nService;
import com.zm.kilacraftAI.skills.framework.Skill;
import com.zm.kilacraftAI.skills.framework.SkillConfig;
import lombok.Getter;
import org.bukkit.configuration.file.FileConfiguration;

import java.io.File;
import java.util.*;

/**
 * 技能配置管理器
 *
 * <p>所有技能（含 Bukkit 查询类）走同一条加载路径 {@code skills/<包>/<类名>.yml}，读取 description /
 * action_descriptions / hints 三键。内置技能以 JAR 内的资源清单为准逐个加载，合并顺序是 JAR 基线 → 英文
 * catalog → 当前语言 catalog → 数据目录同名文件；数据目录里没有 JAR 对应资源的文件属于第三方技能，
 * 文件本身就是它的基础配置，按原样读取。配置文件不落盘：全新安装不会出现 {@code skills/} 目录。</p>
 *
 * <p>缓存以 volatile 不可变快照发布，reload 时整体替换；按需加载走写时复制，读者不会看到空或半成品。</p>
 *
 * @author Zm_Mmm
 * @since 2026-03-30
 */
public class SkillConfigManager {

    private static final String LOG_MODULE = "技能配置";
    private static final String RESOURCE_ROOT = "skills/";

    private final KilacraftAI plugin;
    private final File skillsFolder;
    /**
     * 技能配置快照，key = 包名.技能名，保持加载顺序
     */
    private volatile Map<String, SkillConfig> skillConfigs = Map.of();
    /**
     * 最近创建的管理器；内置技能在构造时经它取配置
     */
    @Getter
    private static SkillConfigManager instance;

    public SkillConfigManager(KilacraftAI plugin) {
        this.plugin = plugin;
        this.skillsFolder = new File(plugin.getDataFolder(), "skills");
        instance = this;
    }

    /**
     * 加载全部技能配置：先按 JAR 内置资源清单逐个加载（外部同名文件作为覆盖参与合并），
     * 再并上数据目录里没有 JAR 对应资源的第三方配置
     */
    public void loadAllSkillConfigs() {
        Map<String, SkillConfig> loaded = new LinkedHashMap<>();
        Set<String> builtIn = new HashSet<>();
        for (String resource : ConfigResourceUtil.listResourceFiles(plugin, RESOURCE_ROOT)) {
            if (!resource.endsWith(".yml")) {
                continue;
            }
            String relative = resource.substring(RESOURCE_ROOT.length());
            int separator = relative.indexOf('/');
            if (separator <= 0 || separator == relative.length() - 1) {
                continue;
            }
            builtIn.add(relative);
            loadSkillConfig(loaded, relative.substring(0, separator), relative.substring(separator + 1, relative.length() - 4), resource);
        }

        File[] packageFolders = skillsFolder.listFiles(File::isDirectory);
        if (packageFolders != null) {
            for (File packageFolder : packageFolders) {
                File[] files = packageFolder.listFiles((dir, name) -> name.endsWith(".yml"));
                if (files == null) {
                    continue;
                }
                Arrays.sort(files, Comparator.comparing(File::getName));
                for (File file : files) {
                    String relative = packageFolder.getName() + "/" + file.getName();
                    if (builtIn.contains(relative)) {
                        continue;
                    }
                    String skillName = file.getName().substring(0, file.getName().length() - 4);
                    loadSkillConfig(loaded, packageFolder.getName(), skillName, RESOURCE_ROOT + relative);
                }
            }
        }

        skillConfigs = Collections.unmodifiableMap(loaded);
        PluginLoggerUtil.info(LOG_MODULE, "已加载 {} 个技能配置", loaded.size());
    }

    private void loadSkillConfig(Map<String, SkillConfig> target, String packageName, String skillName, String resourcePath) {
        try {
            FileConfiguration config = ConfigResourceUtil.toConfiguration(ConfigResourceUtil.loadMergedMap(plugin, resourcePath), resourcePath);
            SkillConfig skillConfig = new SkillConfig(packageName, skillName, config.getString("description", ""), getActionDescriptions(config), getHints(config), extractCustomFields(config));
            target.put(packageName + "." + skillName, skillConfig);
        } catch (Exception e) {
            PluginLoggerUtil.error(LOG_MODULE, I18nService.tr("加载技能配置失败：{}", resourcePath), e);
        }
    }

    /**
     * 指定技能的配置（缓存查找，key = 包名.类名）。未加载过的技能按需加载一次：
     * JAR 有它的资源或数据目录有它的文件时返回合并后的配置，都没有时返回 {@code null}（第三方技能使用自身默认）
     */
    public SkillConfig getSkillConfig(Skill skill) {
        String key = cacheKey(skill);
        SkillConfig cached = skillConfigs.get(key);
        if (cached != null) {
            return cached;
        }
        return loadOnDemand(skill, key);
    }

    /**
     * 按 包名.技能名 查找已加载的配置；不存在时返回 {@code null}
     */
    public SkillConfig getSkillConfig(String packageName, String skillName) {
        return skillConfigs.get(packageName + "." + skillName);
    }

    private synchronized SkillConfig loadOnDemand(Skill skill, String key) {
        SkillConfig cached = skillConfigs.get(key);
        if (cached != null) {
            return cached;
        }
        String packageName = resolvePackage(skill);
        String skillName = skill.getClass().getSimpleName();
        String resourcePath = RESOURCE_ROOT + packageName + "/" + skillName + ".yml";
        if (!ConfigResourceUtil.hasResource(plugin, resourcePath) && !new File(skillsFolder, packageName + "/" + skillName + ".yml").isFile()) {
            return null;
        }
        Map<String, SkillConfig> updated = new LinkedHashMap<>(skillConfigs);
        loadSkillConfig(updated, packageName, skillName, resourcePath);
        skillConfigs = Collections.unmodifiableMap(updated);
        return skillConfigs.get(key);
    }

    private static String cacheKey(Skill skill) {
        return resolvePackage(skill) + "." + skill.getClass().getSimpleName();
    }

    /**
     * 从 Skill 实例派生配置目录名（包名叶子段）
     */
    private static String resolvePackage(Skill skill) {
        Package pkg = skill.getClass().getPackage();
        String full = pkg != null ? pkg.getName() : "";
        int idx = full.lastIndexOf('.');
        return idx >= 0 ? full.substring(idx + 1) : full;
    }

    /**
     * 提取自定义字段（排除标准字段 description / action_descriptions / hints）
     */
    private static Map<String, String> extractCustomFields(FileConfiguration config) {
        Map<String, String> custom = new LinkedHashMap<>();
        Set<String> standardKeys = Set.of("description", "action_descriptions", "hints");
        for (String key : config.getKeys(false)) {
            if (standardKeys.contains(key)) {
                continue;
            }
            // 只缓存字符串值字段（跳过 ConfigurationSection）
            if (config.isString(key)) {
                String value = config.getString(key);
                if (value != null && !value.isEmpty()) {
                    custom.put(key, value);
                }
            }
        }
        return custom;
    }

    /**
     * 从配置文件获取动作描述 (Map 格式)
     */
    private static Map<String, String> getActionDescriptions(FileConfiguration config) {
        Map<String, String> descriptions = new LinkedHashMap<>();
        if (config.isConfigurationSection("action_descriptions")) {
            var section = config.getConfigurationSection("action_descriptions");
            for (String key : section.getKeys(false)) {
                descriptions.put(key, section.getString(key));
            }
        }
        return descriptions;
    }

    /**
     * 从配置文件获取提示信息 (List 格式)
     */
    private static List<String> getHints(FileConfiguration config) {
        return new ArrayList<>(config.getStringList("hints"));
    }

    /**
     * 热重载所有技能配置
     */
    public void reloadAllConfigs() {
        loadAllSkillConfigs();
        PluginLoggerUtil.info(LOG_MODULE, "技能配置重载完成");
    }
}
