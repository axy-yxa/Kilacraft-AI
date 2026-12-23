package com.zm.kilacraftAI.config;

import com.zm.kilacraftAI.common.util.ConfigResourceUtil;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * 配置树结构版本标记：数据目录根下的 {@value #FILE_NAME} 属性文件，独立于 {@code config.yml}。
 *
 * <p>标记是否存在、等于 / 低于 / 高于当前 schema，决定启动时是全新初始化、按需补齐、归档重建还是降级警告；
 * 它是重建流程最后一步才写入的“提交点”——中途崩溃时标记不变，下次启动仍能判定为未完成并幂等续做。
 * {@code language} 记录生成功能配置时使用的语言：功能配置的文本不随语言切换（换语言的做法是删除后重新生成），
 * 按需补齐缺掉的文件时必须用同一语言，与 {@code settings.language} 不一致时只告警。</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-21
 */
public final class ConfigSchemaMarker {

    /**
     * 当前配置树结构版本；只有配置结构或默认模板变化时才递增，不随插件版本
     */
    public static final int CURRENT_SCHEMA = 3;

    /**
     * 从该结构版本起，可定制资源（language / intent_prompts / personalities / 技能配置）不再落盘，
     * 数据目录里这些路径上的文件只会是服主手写的稀疏覆盖；标记缺失时靠功能配置有没有内嵌 {@code _en} 字段区分新旧布局
     */
    public static final int OVERLAY_SCHEMA = 3;

    /**
     * 标记文件名（数据目录根）
     */
    public static final String FILE_NAME = "config-schema-version";

    /**
     * 标记内容：schema、写入时的插件版本、生成语言与时间
     *
     * @param schema   配置树结构版本
     * @param plugin   写入标记时的插件版本（数据目录里唯一记录旧插件版本的地方）
     * @param language 生成功能配置所用的语言代码
     * @param at       写入时间（ISO-8601 带偏移）
     */
    public record Marker(int schema, String plugin, String language, String at) {
    }

    private ConfigSchemaMarker() {
    }

    /**
     * 读取标记。文件不存在、无法解析、缺少 schema 或 schema 不是正整数时一律视为不存在。
     *
     * @return 标记；视为不存在时返回 {@code null}
     */
    public static Marker read(Path dataFolder) {
        Path file = dataFolder.resolve(FILE_NAME);
        if (!Files.isRegularFile(file)) {
            return null;
        }
        Properties properties = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            properties.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (IOException | IllegalArgumentException e) {
            return null;
        }
        int schema;
        try {
            schema = Integer.parseInt(properties.getProperty("schema", "").trim());
        } catch (NumberFormatException e) {
            return null;
        }
        if (schema <= 0) {
            return null;
        }
        return new Marker(schema, properties.getProperty("plugin", ""), properties.getProperty("language", ""), properties.getProperty("at", ""));
    }

    /**
     * 写入标记（临时文件 + 原子改名，崩溃后不会出现半截内容）
     */
    public static void write(Path dataFolder, Marker marker) throws IOException {
        String text = """
                schema=%d
                plugin=%s
                language=%s
                at=%s
                """.formatted(marker.schema(), marker.plugin(), marker.language(), marker.at());
        ConfigResourceUtil.writeAtomically(dataFolder.resolve(FILE_NAME), text.getBytes(StandardCharsets.UTF_8));
    }
}
