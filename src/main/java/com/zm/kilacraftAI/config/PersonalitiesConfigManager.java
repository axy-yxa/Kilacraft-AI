package com.zm.kilacraftAI.config;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.util.ConfigResourceUtil;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.i18n.I18nService;

import java.io.File;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 人格配置管理器
 *
 * <p>人格以稳定的 id 为身份，显示名只是给人看的文本：{@code personalities.<id>.name} 与 {@code personalities.<id>.prompt}，
 * 另有所有人格共享的 {@code common_prompt}。内置人格的 id 是保留字，服主在同一个 id 下写覆盖就是替换内置条目；
 * 自定义人格的 id 就是它的显示名，所以升级前按名字保存的对话历史不用迁移。id 与显示名全程不归一化——
 * 不 trim、不改大小写——旧数据的键是原样保存的，任何归一化都会让一部分历史对不上。</p>
 *
 * <p>配置从合并后的 SnakeYAML 映射直接读取，不走 Bukkit 的路径语义：后者把 key 里的点当作路径分隔符，
 * 带点的人格名会被静默丢弃。显示名重复时只保留先出现的那个，{@code 显示名 → id} 的索引因此永远无歧义。
 * 缓存用 volatile 整体替换发布，reload 期间并发读者看到的是旧快照或新快照，不会是空的或半成品。</p>
 *
 * @author Zm_Mmm
 * @since 2026-03-26
 */
public class PersonalitiesConfigManager {

    private static final String LOG_MODULE = "人格配置";
    private static final String RESOURCE_PATH = "personalities.yml";

    /**
     * 一个人格：id 是身份，name 是显示文本
     */
    public record Personality(String id, String name, String prompt) {
    }

    private final KilacraftAI plugin;
    /**
     * id → 人格，保持配置文件的书写顺序
     */
    private volatile Map<String, Personality> personalities = Map.of();
    /**
     * 显示名 → id；加载时已保证显示名唯一
     */
    private volatile Map<String, String> idsByDisplayName = Map.of();
    private volatile String commonPrompt = "";

    public PersonalitiesConfigManager(KilacraftAI plugin) {
        this.plugin = plugin;
        loadConfig();
    }

    /**
     * 加载配置：JAR 基线 → 英文 catalog → 当前语言 catalog → 数据目录外部覆盖
     */
    public void loadConfig() {
        try {
            Map<String, Object> merged = ConfigResourceUtil.loadMergedMap(plugin, RESOURCE_PATH);

            Map<String, Personality> loaded = new LinkedHashMap<>();
            Map<String, String> idsByName = new HashMap<>();
            if (merged.get("personalities") instanceof Map<?, ?> entries) {
                for (Map.Entry<?, ?> entry : entries.entrySet()) {
                    String id = String.valueOf(entry.getKey());
                    if (id.isBlank()) {
                        continue;
                    }
                    if (!(entry.getValue() instanceof Map<?, ?> fields)) {
                        PluginLoggerUtil.warn(LOG_MODULE, "人格 {} 的定义不是映射，已跳过", id);
                        continue;
                    }
                    // 没写 name 的自定义人格以 id 作为显示名
                    String name = text(fields.get("name"), id);
                    String prompt = text(fields.get("prompt"), "");
                    if (prompt.isBlank()) {
                        PluginLoggerUtil.warn(LOG_MODULE, "人格 {} 没有提示词，已跳过", id);
                        continue;
                    }
                    String owner = idsByName.get(name);
                    if (owner != null) {
                        PluginLoggerUtil.warn(LOG_MODULE, "显示名「{}」同时属于 {} 与 {}，按名称引用会有歧义，后者已忽略", name, owner, id);
                        continue;
                    }
                    idsByName.put(name, id);
                    loaded.put(id, new Personality(id, name, prompt));
                }
            }

            this.commonPrompt = text(merged.get("common_prompt"), "");
            this.idsByDisplayName = Map.copyOf(idsByName);
            this.personalities = Collections.unmodifiableMap(loaded);
            PluginLoggerUtil.info(LOG_MODULE, "人格配置加载完成，共 {} 个人格", loaded.size());
            PluginLoggerUtil.debug(LOG_MODULE, "人格清单：{}", loaded.values().stream().map(p -> p.id() + " → " + p.name()).collect(Collectors.joining(", ")));
        } catch (Exception e) {
            PluginLoggerUtil.error(LOG_MODULE, I18nService.tr("加载人格配置文件失败：{}", new File(plugin.getDataFolder(), RESOURCE_PATH).getAbsolutePath()), e);
        }
    }

    private static String text(Object value, String fallback) {
        if (value == null) {
            return fallback;
        }
        String text = value instanceof String ? (String) value : String.valueOf(value);
        return text.isBlank() ? fallback : text;
    }

    /**
     * 把人格 token 解析成 id：先精确匹配 id，再精确匹配显示名；都不是时返回 {@code null}。
     * 插件命令与 MythicMobs 占位符都经这里，所以两种写法指向同一段对话历史
     */
    public String resolveId(String token) {
        if (token == null) {
            return null;
        }
        if (personalities.containsKey(token)) {
            return token;
        }
        return idsByDisplayName.get(token);
    }

    /**
     * 指定 id 的人格提示词（公共提示词 + 人格专属提示词）；不存在时返回 {@code null}
     */
    public String getPersonalityPrompt(String id) {
        Personality personality = personalities.get(id);
        if (personality == null) {
            return null;
        }
        return commonPrompt.isEmpty() ? personality.prompt() : commonPrompt + "\n" + personality.prompt();
    }

    /**
     * 全部人格的 id，保持配置文件的书写顺序
     */
    public Set<String> getAllPersonalities() {
        return personalities.keySet();
    }

    /**
     * 指定 id 的显示名；不存在时返回 {@code null}
     */
    public String getDisplayName(String id) {
        Personality personality = personalities.get(id);
        return personality != null ? personality.name() : null;
    }

    /**
     * 供提示信息使用的清单，每项写作 {@code id (显示名)}：id 是可以原样填进命令与占位符的 token
     */
    public String describeAll() {
        return personalities.values().stream().map(p -> p.id() + " (" + p.name() + ")").collect(Collectors.joining(", "));
    }

    /**
     * 重新加载配置文件
     */
    public void reload() {
        PluginLoggerUtil.info(LOG_MODULE, "正在重新加载人格配置...");
        loadConfig();
        PluginLoggerUtil.info(LOG_MODULE, "人格配置加载完成");
    }
}
