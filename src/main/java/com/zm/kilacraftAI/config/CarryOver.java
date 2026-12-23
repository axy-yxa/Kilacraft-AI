package com.zm.kilacraftAI.config;

import com.zm.kilacraftAI.common.util.ConfigResourceUtil;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.common.util.YamlOverlayWriter;
import com.zm.kilacraftAI.i18n.I18nService;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 逃生配置回填：按 {@link CarryOverSpec} 把旧配置里的连接与密钥等字段写进新生成的功能配置。
 *
 * <p>旧值从归档读取；存在且非空才覆盖（空字符串不压过新默认，尤其是 API Key），数字 {@code 0} 与布尔
 * {@code false} 是有效值。写入经 {@link YamlOverlayWriter}：目标路径在新默认里不存在或类型不兼容时跳过并告警。
 * 只修改 staging 里的新文件，不碰旧文件与归档；回填失败不回滚已成功的归档。日志与启动提示只列字段路径，
 * 绝不输出密钥或密码的值。</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-21
 */
final class CarryOver implements ConfigRebuilder.Contribution {

    private static final String LOG_MODULE = "配置升级";
    private final ClassLoader loader;

    CarryOver(ClassLoader loader) {
        this.loader = loader;
    }

    @Override
    public List<String> apply(int fromSchema, Path archive, Path staging) throws IOException {
        // 旧文件已是当前布局（同一结构内重新生成）时没有跨版本步骤可复合，逃生路径新旧同名
        List<CarryOverSpec.Entry> entries = fromSchema == ConfigSchemaMarker.CURRENT_SCHEMA ? CarryOverSpec.currentLayout(loader) : CarryOverSpec.chain(loader, fromSchema, ConfigSchemaMarker.CURRENT_SCHEMA);
        if (entries == null) {
            PluginLoggerUtil.warn(LOG_MODULE, I18nService.tr("缺少 schema v{} 到 v{} 的逃生配置步骤，未做回填"), fromSchema, ConfigSchemaMarker.CURRENT_SCHEMA);
            return List.of();
        }

        Map<String, Map<String, Object>> oldFiles = new LinkedHashMap<>();
        Map<String, Map<String, Object>> overlays = new LinkedHashMap<>();
        for (CarryOverSpec.Entry entry : entries) {
            Map<String, Object> old = oldFiles.computeIfAbsent(entry.file(), file -> readMap(archive.resolve(file)));
            Object value = valueAt(old, entry.originalPath());
            if (value == null || (value instanceof String text && text.isEmpty())) {
                continue;
            }
            overlays.computeIfAbsent(entry.file(), file -> new LinkedHashMap<>()).put(entry.currentPath(), value);
        }

        List<String> applied = new ArrayList<>();
        int carried = 0;
        for (Map.Entry<String, Map<String, Object>> file : overlays.entrySet()) {
            Path staged = staging.resolve(file.getKey());
            if (!Files.isRegularFile(staged)) {
                PluginLoggerUtil.warn(LOG_MODULE, I18nService.tr("回填目标文件不存在: {}"), file.getKey());
                continue;
            }
            YamlOverlayWriter.Outcome outcome = YamlOverlayWriter.write(Files.readString(staged, StandardCharsets.UTF_8), file.getValue());
            for (YamlOverlayWriter.Skipped skipped : outcome.skipped()) {
                PluginLoggerUtil.warn(LOG_MODULE, I18nService.tr("逃生字段未回填（{}）: {}"), reason(skipped.reason()), file.getKey() + ":" + skipped.path());
            }
            if (outcome.applied().isEmpty()) {
                continue;
            }
            ConfigResourceUtil.writeAtomically(staged, outcome.text().getBytes(StandardCharsets.UTF_8));
            carried += outcome.applied().size();
            applied.add(file.getKey() + ": " + String.join(", ", outcome.applied()));
        }
        if (applied.isEmpty()) {
            return List.of();
        }
        List<String> notes = new ArrayList<>();
        notes.add(I18nService.tr("已自动保留 {} 项连接与密钥设置（值不显示）", carried));
        notes.addAll(applied.stream().map(line -> "  " + line).toList());
        return notes;
    }

    private static String reason(YamlOverlayWriter.SkipReason reason) {
        return switch (reason) {
            case PATH_NOT_FOUND -> I18nService.tr("新默认配置里没有这个路径");
            case TYPE_MISMATCH -> I18nService.tr("类型与新默认值不一致");
            case NULL_VALUE -> I18nService.tr("旧值为空");
        };
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> readMap(Path file) {
        if (!Files.isRegularFile(file)) {
            return Map.of();
        }
        try (InputStream in = Files.newInputStream(file)) {
            Object loaded = new Yaml().load(in);
            return loaded instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
        } catch (IOException | RuntimeException e) {
            PluginLoggerUtil.warn(LOG_MODULE, I18nService.tr("读取旧配置失败，跳过回填: {}"), file.getFileName());
            return Map.of();
        }
    }

    /**
     * 按点号路径在嵌套映射里取值；路径上任一级缺失返回 {@code null}
     */
    private static Object valueAt(Map<String, Object> root, String path) {
        Object current = root;
        for (String segment : path.split("\\.")) {
            if (!(current instanceof Map<?, ?> map)) {
                return null;
            }
            current = map.get(segment);
            if (current == null) {
                return null;
            }
        }
        return current;
    }
}
