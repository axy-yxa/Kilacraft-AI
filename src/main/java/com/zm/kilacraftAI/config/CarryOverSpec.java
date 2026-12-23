package com.zm.kilacraftAI.config;

import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.i18n.I18nService;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 逃生配置规格：{@code config-schema/migrations/<from>-to-<to>.yml} 声明升级时要把旧配置的哪些字段带进新生成的配置。
 *
 * <p>规格只写路径不写值；{@code file} 只允许是功能配置文件，路径不得为空、不得含通配符或 {@code ..}。
 * 同一文件的条目可以只列路径（新旧同名），也可以用 {@code from}/{@code to} 改名。跨版本升级把各步复合成
 * 一张改名表：后一步的 {@code from} 如果是前一步改出来的路径，就折算回原始旧路径，于是对原始旧文件只读一次。
 * 加载校验不通过时整份规格作废并告警，不使用任何猜测。</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-21
 */
final class CarryOverSpec {

    private static final String ROOT = "config-schema/migrations/";
    private static final String LOG_MODULE = "配置升级";

    /**
     * 一条逃生字段
     *
     * @param file         功能配置文件名
     * @param originalPath 原始旧配置里的路径
     * @param currentPath  新生成配置里的路径
     */
    record Entry(String file, String originalPath, String currentPath) {
    }

    private CarryOverSpec() {
    }

    static String resource(int from, int to) {
        return ROOT + from + "-to-" + to + ".yml";
    }

    /**
     * 从 {@code from} 升到 {@code to} 的复合逃生清单；缺少其中任一步或某步不合法时返回 {@code null}
     */
    static List<Entry> chain(ClassLoader loader, int from, int to) {
        Map<String, Map<String, String>> currentByOriginal = new LinkedHashMap<>();
        for (int step = from; step < to; step++) {
            List<Entry> entries = step(loader, step, step + 1);
            if (entries == null) {
                return null;
            }
            for (Entry entry : entries) {
                Map<String, String> table = currentByOriginal.computeIfAbsent(entry.file(), key -> new LinkedHashMap<>());
                String original = entry.originalPath();
                for (Map.Entry<String, String> known : table.entrySet()) {
                    if (known.getValue().equals(original)) {
                        original = known.getKey();
                        break;
                    }
                }
                table.put(original, entry.currentPath());
            }
        }
        List<Entry> entries = new ArrayList<>();
        currentByOriginal.forEach((file, table) -> table.forEach((original, current) -> entries.add(new Entry(file, original, current))));
        return List.copyOf(entries);
    }

    /**
     * 文件已经是当前布局时（同一结构内重新生成功能配置）的逃生清单：到当前版本为止的复合表，旧路径与新路径同名。
     * 缺少任一步规格时同样返回 {@code null}
     */
    static List<Entry> currentLayout(ClassLoader loader) {
        List<Entry> chain = chain(loader, ConfigRebuilder.LEGACY_SCHEMA, ConfigSchemaMarker.CURRENT_SCHEMA);
        return chain == null ? null : chain.stream().map(entry -> new Entry(entry.file(), entry.currentPath(), entry.currentPath())).toList();
    }

    /**
     * 一步规格的条目（不复合）；文件不存在、无法解析或不合法时告警并返回 {@code null}
     */
    static List<Entry> step(ClassLoader loader, int from, int to) {
        String resource = resource(from, to);
        Map<String, Object> spec = load(loader, resource);
        if (spec == null) {
            return null;
        }
        try {
            return parse(resource, spec);
        } catch (IllegalArgumentException e) {
            PluginLoggerUtil.warn(LOG_MODULE, I18nService.tr("逃生配置规格 {} 不合法，未做回填: {}"), resource, e.getMessage());
            return null;
        }
    }

    /**
     * 读取一份规格文件；不存在或无法解析时返回 {@code null}
     */
    static Map<String, Object> load(ClassLoader loader, String resource) {
        try (InputStream in = loader.getResourceAsStream(resource)) {
            if (in == null) {
                return null;
            }
            Object loaded = new Yaml().load(in);
            if (!(loaded instanceof Map<?, ?> map)) {
                PluginLoggerUtil.warn(LOG_MODULE, I18nService.tr("逃生配置规格 {} 不是映射，未做回填"), resource);
                return null;
            }
            Map<String, Object> spec = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                spec.put(String.valueOf(entry.getKey()), entry.getValue());
            }
            return spec;
        } catch (IOException | RuntimeException e) {
            PluginLoggerUtil.warn(LOG_MODULE, I18nService.tr("逃生配置规格 {} 无法解析，未做回填"), resource);
            return null;
        }
    }

    /**
     * 解析并校验一份规格的条目；任何一条不合法都抛出 {@link IllegalArgumentException}
     */
    static List<Entry> parse(String resource, Map<String, Object> spec) {
        List<Entry> entries = new ArrayList<>();
        if (!(spec.get("carry") instanceof List<?> items)) {
            throw new IllegalArgumentException(resource + ": carry 不是列表");
        }
        for (Object item : items) {
            if (!(item instanceof Map<?, ?> mapping)) {
                throw new IllegalArgumentException(resource + ": carry 条目不是映射");
            }
            String file = String.valueOf(mapping.get("file"));
            if (!FunctionalConfigFiles.FILES.contains(file)) {
                throw new IllegalArgumentException(resource + ": file 不是功能配置 " + file);
            }
            if (mapping.get("paths") instanceof List<?> paths) {
                for (Object path : paths) {
                    String checked = check(resource, String.valueOf(path));
                    entries.add(new Entry(file, checked, checked));
                }
            }
            if (mapping.containsKey("from")) {
                String from = check(resource, String.valueOf(mapping.get("from")));
                String to = mapping.containsKey("to") ? check(resource, String.valueOf(mapping.get("to"))) : from;
                entries.add(new Entry(file, from, to));
            }
        }
        return entries;
    }

    private static String check(String resource, String path) {
        if (path == null || path.isBlank() || path.equals("null") || path.contains("*") || path.contains("..") || path.contains("${")) {
            throw new IllegalArgumentException(resource + ": 非法路径 " + path);
        }
        return path;
    }
}
