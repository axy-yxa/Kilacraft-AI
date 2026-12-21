package com.zm.kilacraftAI.config;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.util.ConfigResourceUtil;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.common.util.YamlOverlayWriter;
import com.zm.kilacraftAI.i18n.I18nService;
import com.zm.kilacraftAI.i18n.LanguageProfile;
import com.zm.kilacraftAI.i18n.LanguageRegistry;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 语言文案导出：把当前语言「完整有效」的可定制资源写到数据目录的 {@code exports/<语言代码>/} 下。
 *
 * <p>可定制资源的默认值只在 JAR 里，服主要做稀疏覆盖却看不到 key 路径与默认措辞，这里给出完整参照。
 * 导出目录是惰性的：插件不读取、不归档、不清除它——若导出即成为覆盖文件，「只想看看」的服主会从此
 * 遮蔽全部默认值，回到整份副本永不更新的老问题；服主只把要改的 key 复制到数据目录的真实路径。
 * 导出内容经四级链合并，所以服主已经写下的覆盖也会体现在里面。</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-21
 */
public final class LanguageExporter {

    /**
     * 导出范围
     */
    public static final String SCOPE_LANGUAGE = "language";
    public static final String SCOPE_INTENT = "intent";
    public static final String SCOPE_PERSONALITIES = "personalities";
    public static final String SCOPE_SKILLS = "skills";
    public static final String SCOPE_ALL = "all";

    private static final String LOG_MODULE = "语言导出";
    private static final String EXPORT_ROOT = "exports/";
    private static final String SKILLS_ROOT = "skills";
    private static final List<String> SINGLE_FILES = List.of("language.yml", "intent_prompts.yml", "personalities.yml");
    private static final String HEADER = """
            # =====================================================================
            # Kilacraft-AI 导出文件：{} 当前语言的完整有效内容（含你已经写下的覆盖）。
            # 插件不读取 exports/ 目录。要修改某一项，只把对应的 key 复制到数据目录的 {} 即可，未写的 key 继续使用默认值。
            # Exported by Kilacraft-AI: the complete effective text of "{}" in the current language,
            # including overrides you already wrote. The plugin never reads exports/.
            # To change an item, copy just that key to {} in the data folder; keys you leave out keep their defaults.
            # =====================================================================
            """;

    /**
     * 一次导出的结果
     *
     * @param language 语言代码
     * @param directory 导出目录
     * @param exported  已写出的资源路径
     * @param failed    未能写出的资源路径
     */
    public record Result(String language, Path directory, List<String> exported, List<String> failed) {
    }

    private final KilacraftAI plugin;

    public LanguageExporter(KilacraftAI plugin) {
        this.plugin = plugin;
    }

    /**
     * 范围取值是否合法（{@link #SCOPE_LANGUAGE} / {@link #SCOPE_INTENT} / {@link #SCOPE_PERSONALITIES} / {@link #SCOPE_SKILLS} / {@link #SCOPE_ALL}）
     */
    public static boolean supports(String scope) {
        return SCOPE_LANGUAGE.equals(scope) || SCOPE_INTENT.equals(scope) || SCOPE_PERSONALITIES.equals(scope) || SCOPE_SKILLS.equals(scope) || SCOPE_ALL.equals(scope);
    }

    /**
     * 范围对应的资源路径，保持导出顺序
     */
    public List<String> resources(String scope) {
        if (SCOPE_SKILLS.equals(scope)) {
            return skillResources();
        }
        if (SCOPE_ALL.equals(scope)) {
            List<String> all = new ArrayList<>(SINGLE_FILES);
            all.addAll(skillResources());
            return all;
        }
        return List.of(switch (scope) {
            case SCOPE_LANGUAGE -> "language.yml";
            case SCOPE_INTENT -> "intent_prompts.yml";
            case SCOPE_PERSONALITIES -> "personalities.yml";
            default -> throw new IllegalArgumentException("未知的导出范围: " + scope);
        });
    }

    /**
     * 导出指定范围；调用方须先用 {@link #supports} 校验范围
     */
    public Result export(String scope) {
        LanguageProfile language = LanguageRegistry.current();
        Path directory = plugin.getDataFolder().toPath().resolve(EXPORT_ROOT + language.code());
        List<String> exported = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        for (String resource : resources(scope)) {
            try {
                Map<String, Object> merged = ConfigResourceUtil.loadMergedMap(plugin, resource);
                String text = HEADER.replace("{}", resource) + YamlOverlayWriter.dump(merged);
                ConfigResourceUtil.writeAtomically(directory.resolve(resource), text.getBytes(StandardCharsets.UTF_8));
                exported.add(resource);
            } catch (IOException | RuntimeException e) {
                failed.add(resource);
                PluginLoggerUtil.error(LOG_MODULE, I18nService.tr("导出语言文案失败: {}", resource), e);
            }
        }
        return new Result(language.code(), directory, List.copyOf(exported), List.copyOf(failed));
    }

    private List<String> skillResources() {
        return ConfigResourceUtil.listResourceFiles(plugin, SKILLS_ROOT).stream().filter(path -> path.endsWith(".yml")).toList();
    }
}
