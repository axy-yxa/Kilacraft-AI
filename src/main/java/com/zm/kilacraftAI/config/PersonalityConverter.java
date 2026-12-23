package com.zm.kilacraftAI.config;

import com.zm.kilacraftAI.common.util.ConfigResourceUtil;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.common.util.YamlOverlayWriter;
import com.zm.kilacraftAI.i18n.I18nService;
import com.zm.kilacraftAI.i18n.LanguageRegistry;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 人格配置转换：把 2.x 的 {@code personalities.yml} / {@code personalities_<语言>.yml} 折算成 3.0.0 的稀疏覆盖文件。
 *
 * <p>2.x 的文件以人格名为顶层键、提示词正文为值；中文服读 {@code personalities.yml}，其他语言读
 * {@code personalities_<语言>.yml}，按归档里旧 {@code settings.language} 只取当时活跃的那一份。判定以 JAR 的同语言文本为准：
 * 键是内置人格名且提示词相同视为未改动，丢弃后走 JAR；提示词不同、且不等于旧版本出厂过的任何一段文本，才视为改过，
 * 写成 {@code personalities.<内置id>.prompt}；不是内置名的键是自定义人格，以原名作 id 写出 {@code name} 与 {@code prompt}；
 * {@code common_prompt} 不同才覆盖。比较前归一化换行并去掉首尾空白，CRLF 文件或换一种写法的同一段文字不算改过。
 * 没有要保留的条目时不生成文件。</p>
 *
 * <p>「旧版本出厂过的文本」列在 {@code config-schema/migrations/<from>-to-<to>-personalities.yml}（语言 → 内置 id → 文本）：
 * 内置提示词在版本之间改过版时，服主没改过的旧条目也会与当前文本不相等，不对照这份表就会被当成改过的覆盖留下来。
 * 只往 staging 写文件，旧文件留在归档里。</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-21
 */
final class PersonalityConverter implements ConfigRebuilder.Contribution {

    private static final String LOG_MODULE = "配置升级";
    private static final String RESOURCE_PATH = "personalities.yml";
    private static final String COMMON_PROMPT = "common_prompt";
    private static final String PERSONALITIES = "personalities";
    private static final String MIGRATIONS = "config-schema/migrations/";

    private final ClassLoader loader;

    PersonalityConverter(ClassLoader loader) {
        this.loader = loader;
    }

    @Override
    public List<String> apply(int fromSchema, Path archive, Path staging) throws IOException {
        if (fromSchema >= ConfigSchemaMarker.OVERLAY_SCHEMA) {
            // 2.x 的平铺格式只存在于更早的布局；之后数据目录里的 personalities.yml 已是稀疏覆盖，重新生成功能配置时原样保留
            return List.of();
        }
        String language = ConfigRebuilder.oldLanguage(archive);
        String legacyFile = LanguageRegistry.defaultCode().equals(language) ? RESOURCE_PATH : "personalities_" + language + ".yml";
        Path legacy = archive.resolve(legacyFile);
        if (!Files.isRegularFile(legacy)) {
            return List.of();
        }
        Map<String, Object> old = readLegacy(legacy, legacyFile);
        if (old == null) {
            return List.of();
        }
        Map<String, Object> shipped = ConfigResourceUtil.loadShippedMap(loader, language, RESOURCE_PATH);
        Map<String, String> builtInIdsByName = new HashMap<>();
        Map<String, String> builtInPromptsById = new HashMap<>();
        if (shipped.get(PERSONALITIES) instanceof Map<?, ?> entries) {
            for (Map.Entry<?, ?> entry : entries.entrySet()) {
                if (entry.getValue() instanceof Map<?, ?> fields && fields.get("name") instanceof String name) {
                    builtInIdsByName.put(name, String.valueOf(entry.getKey()));
                    builtInPromptsById.put(String.valueOf(entry.getKey()), String.valueOf(fields.get("prompt")));
                }
            }
        }
        Map<String, List<String>> superseded = supersededDefaults(fromSchema, language);

        Map<String, Map<String, Object>> preserved = new LinkedHashMap<>();
        List<String> custom = new ArrayList<>();
        List<String> changedBuiltIns = new ArrayList<>();
        for (Map.Entry<String, Object> entry : old.entrySet()) {
            String name = entry.getKey();
            if (COMMON_PROMPT.equals(name) || name.isBlank()) {
                continue;
            }
            if (!(entry.getValue() instanceof String prompt) || prompt.isBlank()) {
                if (entry.getValue() instanceof Map<?, ?>) {
                    PluginLoggerUtil.warn(LOG_MODULE, I18nService.tr("旧人格配置 {} 里的「{}」不是提示词文本，未保留"), legacyFile, name);
                }
                continue;
            }
            String id = builtInIdsByName.get(name);
            if (id == null) {
                Map<String, Object> fields = new LinkedHashMap<>();
                fields.put("name", name);
                fields.put("prompt", prompt);
                preserved.put(name, fields);
                custom.add(name);
            } else if (!sameText(prompt, builtInPromptsById.get(id)) && !shippedBefore(superseded, id, prompt)) {
                preserved.put(id, Map.of("prompt", prompt));
                changedBuiltIns.add(name);
            }
        }
        String oldCommon = old.containsKey(COMMON_PROMPT) ? text(old.get(COMMON_PROMPT)) : null;
        boolean commonChanged = oldCommon != null && !sameText(oldCommon, text(shipped.get(COMMON_PROMPT)));
        if (preserved.isEmpty() && !commonChanged) {
            return List.of();
        }

        Map<String, Object> sparse = new LinkedHashMap<>();
        if (commonChanged) {
            sparse.put(COMMON_PROMPT, oldCommon);
        }
        if (!preserved.isEmpty()) {
            sparse.put(PERSONALITIES, preserved);
        }
        String content = "# " + I18nService.tr("Kilacraft-AI 人格覆盖文件（升级时由 {} 转换而来）", legacyFile) + "\n# " + I18nService.tr("只写在这里的条目生效，其余使用插件内置文本；删掉某个条目即恢复内置文本") + "\n\n" + YamlOverlayWriter.dump(sparse);
        ConfigResourceUtil.writeAtomically(staging.resolve(RESOURCE_PATH), content.getBytes(StandardCharsets.UTF_8));

        List<String> notes = new ArrayList<>();
        if (!custom.isEmpty()) {
            notes.add(I18nService.tr("人格配置已折算为 personalities.yml：自定义人格 {} 个（{}）", custom.size(), String.join(", ", custom)));
        }
        if (!changedBuiltIns.isEmpty()) {
            notes.add(I18nService.tr("改过的内置人格提示词已保留：{}（删除 personalities.yml 里的对应条目即改用新版）", String.join(", ", changedBuiltIns)));
        }
        if (commonChanged) {
            notes.add(I18nService.tr("改过的 common_prompt 已保留"));
        }
        return notes;
    }

    /**
     * 旧版本出厂过、当前文本之外的内置人格提示词：内置 id → 文本。规格文件缺失或不合法时为空，只按当前文本比较
     */
    private Map<String, List<String>> supersededDefaults(int fromSchema, String language) {
        String resource = MIGRATIONS + fromSchema + "-to-" + ConfigSchemaMarker.CURRENT_SCHEMA + "-personalities.yml";
        Map<String, Object> spec = CarryOverSpec.load(loader, resource);
        if (spec == null) {
            return Map.of();
        }
        try {
            return parseSuperseded(resource, spec, language);
        } catch (IllegalArgumentException e) {
            PluginLoggerUtil.warn(LOG_MODULE, I18nService.tr("旧人格出厂文本 {} 不合法，只按当前文本比较: {}"), resource, e.getMessage());
            return Map.of();
        }
    }

    /**
     * 解析规格里指定语言的出厂文本；任何一处结构不对都抛出 {@link IllegalArgumentException}
     */
    private static Map<String, List<String>> parseSuperseded(String resource, Map<String, Object> spec, String language) {
        Map<String, List<String>> result = new HashMap<>();
        for (Map.Entry<String, Object> byLanguage : spec.entrySet()) {
            if (!(byLanguage.getValue() instanceof Map<?, ?> byId)) {
                throw new IllegalArgumentException(resource + ": " + byLanguage.getKey() + " 不是映射");
            }
            for (Map.Entry<?, ?> entry : byId.entrySet()) {
                String path = resource + ": " + byLanguage.getKey() + "." + entry.getKey();
                if (!(entry.getValue() instanceof List<?> texts) || texts.isEmpty()) {
                    throw new IllegalArgumentException(path + " 不是非空列表");
                }
                List<String> copies = new ArrayList<>();
                for (Object text : texts) {
                    if (!(text instanceof String copy) || copy.isBlank()) {
                        throw new IllegalArgumentException(path + " 含非文本项");
                    }
                    copies.add(copy);
                }
                if (byLanguage.getKey().equals(language)) {
                    result.put(String.valueOf(entry.getKey()), List.copyOf(copies));
                }
            }
        }
        return result;
    }

    private static boolean shippedBefore(Map<String, List<String>> superseded, String id, String prompt) {
        for (String text : superseded.getOrDefault(id, List.of())) {
            if (sameText(prompt, text)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 读 2.x 文件的顶层映射；顶层不是映射或无法解析时告警并返回 {@code null}
     */
    private static Map<String, Object> readLegacy(Path legacy, String legacyFile) {
        try (InputStream in = Files.newInputStream(legacy)) {
            Object loaded = new Yaml().load(in);
            if (!(loaded instanceof Map<?, ?> map)) {
                PluginLoggerUtil.warn(LOG_MODULE, I18nService.tr("旧人格配置 {} 没有人格条目，未做转换"), legacyFile);
                return null;
            }
            Map<String, Object> flat = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                flat.put(String.valueOf(entry.getKey()), entry.getValue());
            }
            return flat;
        } catch (IOException | RuntimeException e) {
            PluginLoggerUtil.warn(LOG_MODULE, I18nService.tr("旧人格配置 {} 无法解析，未做转换"), legacyFile);
            return null;
        }
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    /**
     * 两段提示词是否是同一段文字：只比较内容，不比较换行风格与首尾空白
     */
    private static boolean sameText(String left, String right) {
        return normalize(left).equals(normalize(right));
    }

    private static String normalize(String text) {
        return text == null ? "" : text.replace("\r\n", "\n").strip();
    }
}
