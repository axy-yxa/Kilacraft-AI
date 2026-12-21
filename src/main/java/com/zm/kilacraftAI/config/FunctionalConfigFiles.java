package com.zm.kilacraftAI.config;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.util.ConfigResourceUtil;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.common.util.YamlOverlayWriter;
import com.zm.kilacraftAI.i18n.I18nService;
import com.zm.kilacraftAI.i18n.LanguageProfile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 功能配置清单与生成器：服主拥有、只生成一次的 8 个文件（{@code config.yml}、{@code llm.yml} …）。
 *
 * <p>生成 = JAR 基线文本 + 该语言 catalog 的稀疏译文，经 {@link YamlOverlayWriter} 写出，
 * 中英双语注释逐字节保留。新生成的文件只含基础 key，值是生成语言的文本；文件存在后永不自动覆盖——
 * 同 schema 下缺掉的文件按 {@code onlyMissing} 补齐，归档重建则用 {@code onlyMissing=false} 写进 staging 目录。
 * Manager 因此不必再各自落盘，文件缺失时走代码默认。</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-21
 */
public final class FunctionalConfigFiles {

    /**
     * 功能配置清单，也是生成顺序
     */
    public static final List<String> FILES = List.of("config.yml", "llm.yml", "web.yml", "admin.yml", "behavior.yml", "database.yml", "knowledge.yml", "output.yml");

    private static final String LOG_MODULE = "配置管理";

    /**
     * 一次生成的结果
     *
     * @param generated 本次写入的文件
     * @param kept      因已存在而保留未动的文件
     * @param failed    未能生成的文件（JAR 缺少基线或写入失败），调用方按“文件缺失 = 代码默认”处理
     */
    public record Result(List<String> generated, List<String> kept, List<String> failed) {
    }

    private final ClassLoader loader;

    public FunctionalConfigFiles(KilacraftAI plugin) {
        this(plugin.getClass().getClassLoader());
    }

    public FunctionalConfigFiles(ClassLoader loader) {
        this.loader = loader;
    }

    /**
     * 生成功能配置到目标目录。
     *
     * @param targetDir   目标目录（数据目录，或归档重建时的 staging 目录）
     * @param language    生成语言：决定叠哪份 catalog，源语言原样输出基线
     * @param onlyMissing {@code true} 时已存在的文件不动（全新安装与按需补齐），{@code false} 时覆盖重写（staging 重建）
     * @return 生成结果；单个文件失败不影响其余文件
     */
    public Result generate(Path targetDir, LanguageProfile language, boolean onlyMissing) {
        Map<String, Map<String, Object>> catalog = ConfigResourceUtil.catalog(loader, language.code());
        List<String> generated = new ArrayList<>();
        List<String> kept = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        for (String file : FILES) {
            Path target = targetDir.resolve(file);
            if (onlyMissing && Files.exists(target)) {
                kept.add(file);
                continue;
            }
            try (InputStream in = loader.getResourceAsStream(file)) {
                if (in == null) {
                    failed.add(file);
                    PluginLoggerUtil.error(LOG_MODULE, "JAR 内缺少默认配置: {}", file);
                    continue;
                }
                byte[] baseline = in.readAllBytes();
                Map<String, Object> overlays = catalog.getOrDefault(file, Map.of());
                if (overlays.isEmpty()) {
                    ConfigResourceUtil.writeAtomically(target, baseline);
                } else {
                    YamlOverlayWriter.Outcome outcome = YamlOverlayWriter.write(new String(baseline, StandardCharsets.UTF_8), overlays);
                    if (!outcome.skipped().isEmpty()) {
                        PluginLoggerUtil.debug(LOG_MODULE, "功能配置 {} 有译文未匹配到基线路径: {}", file, outcome.skipped());
                    }
                    ConfigResourceUtil.writeAtomically(target, outcome.text().getBytes(StandardCharsets.UTF_8));
                }
                generated.add(file);
            } catch (IOException | RuntimeException e) {
                failed.add(file);
                PluginLoggerUtil.error(LOG_MODULE, I18nService.tr("生成功能配置失败: {}", file), e);
            }
        }
        PluginLoggerUtil.info(LOG_MODULE, "功能配置生成完成（语言：{}）：写入 {} 个，保留 {} 个，失败 {} 个", language.code(), generated.size(), kept.size(), failed.size());
        return new Result(List.copyOf(generated), List.copyOf(kept), List.copyOf(failed));
    }
}
