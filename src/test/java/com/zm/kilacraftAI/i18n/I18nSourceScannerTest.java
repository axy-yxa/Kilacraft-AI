package com.zm.kilacraftAI.i18n;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link I18nSourceScanner} 的扫描契约：注释与 Javadoc 示例不算调用，字符串里的注释符与引号字符字面量
 * 不打断扫描，实参里的嵌套括号不截断，字面量与字符串常量（同文件、跨文件）能解析出键，其余标为动态调用。
 *
 * @author Zm_Mmm
 * @since 2026-12-21
 */
class I18nSourceScannerTest {

    @TempDir
    Path root;

    private I18nSourceScanner.ScanResult scan(String... sources) throws IOException {
        for (int i = 0; i < sources.length; i += 2) {
            Files.writeString(root.resolve(sources[i]), sources[i + 1], StandardCharsets.UTF_8);
        }
        return I18nSourceScanner.scan(root);
    }

    private static List<String> describe(I18nSourceScanner.CallKind kind, I18nSourceScanner.ScanResult result) {
        return result.callsOf(kind).stream().map(call -> call.line() + "=" + (call.module() == null ? "" : call.module() + "|") + (call.key() == null ? "<dynamic>" : call.key().replace("\n", "\\n"))).toList();
    }

    @Test
    @DisplayName("tr：字面量键原样取出（含转义引号与文本块），变量与拼接串标为动态调用，行号指向调用所在行")
    void literalAndDynamicTranslationKeys() throws IOException {
        String source = """
                class A {
                    void m(String dynamic) {
                        I18nService.tr("已加载 {} 个配置", 1);
                        I18nService.tr("带 \\"引号\\" 的键");
                        I18nService.tr(\"""
                多行
                文本块
                \""");
                        I18nService.tr(dynamic);
                        I18nService.tr("前缀" + dynamic);
                    }
                }
                """;

        I18nSourceScanner.ScanResult result = scan("A.java", source);

        assertEquals(List.of("3=已加载 {} 个配置", "4=带 \"引号\" 的键", "5=\\n多行\\n文本块\\n", "9=<dynamic>", "10=<dynamic>"), describe(I18nSourceScanner.CallKind.TR, result));
        assertEquals("I18nService.tr(\"前缀\" + dynamic);", result.callsOf(I18nSourceScanner.CallKind.TR).get(4).context());
    }

    @Test
    @DisplayName("日志：模块名与消息模板都按字面量或字符串常量解析，常量可跨文件；单实参形式没有模块名")
    void logModuleAndTemplateResolution() throws IOException {
        String caller = """
                class A {
                    private static final String MODULE = "技能配置";
                    private static final String LOADED = "已加载 {} 个技能";
                    void m(int n, Exception e) {
                        PluginLoggerUtil.info(MODULE, LOADED, n);
                        PluginLoggerUtil.warn(Other.EXTERNAL, Other.FAILED, e);
                        PluginLoggerUtil.error("技能配置", "扫描失败: {}", e);
                        PluginLoggerUtil.info("只有消息");
                        PluginLoggerUtil.debug(MODULE, dynamicName());
                    }
                }
                """;
        String other = """
                class Other {
                    public static final String EXTERNAL = "外部模块";
                    public static final String FAILED = "加载 {} 失败";
                }
                """;

        I18nSourceScanner.ScanResult result = scan("A.java", caller, "Other.java", other);

        assertEquals(List.of("5=技能配置|已加载 {} 个技能", "6=外部模块|加载 {} 失败", "7=技能配置|扫描失败: {}", "8=只有消息", "9=技能配置|<dynamic>"), describe(I18nSourceScanner.CallKind.LOG, result));
        assertTrue(result.callsOf(I18nSourceScanner.CallKind.LOG).get(4).dynamicKey());
    }

    @Test
    @DisplayName("注释与 Javadoc 里的示例不算调用；字符串里的 // 与 /* 不是注释，也不会截断同一行后面的调用")
    void commentsAreIgnoredButStringsKeepTheirContent() throws IOException {
        String source = """
                class C {
                    // I18nService.tr("注释里的键");
                    /**
                     * 示例：PluginLoggerUtil.info("文档", "示例 {}")
                     */
                    void m(String x) {
                        String url = "http://example.com/*not a comment*/";
                        PluginLoggerUtil.info("模块", "http://x.y/{} 文本", x);
                        I18nService.tr("真键"); /* 块注释 I18nService.tr("块注释里的键") */
                    }
                }
                """;

        I18nSourceScanner.ScanResult result = scan("C.java", source);

        assertEquals(List.of("9=真键"), describe(I18nSourceScanner.CallKind.TR, result));
        assertEquals(List.of("8=模块|http://x.y/{} 文本"), describe(I18nSourceScanner.CallKind.LOG, result));
    }

    @Test
    @DisplayName("全角标点：经 tr 或只被当作数据判断时不报告，直接作为输出才报告；引号字符字面量不打断后续扫描")
    void barePunctuationIsReportedOnlyWhenEmitted() throws IOException {
        String source = """
                class D {
                    void m(String x, String y) {
                        String a = I18nService.tr("：");
                        if (x.contains("，") || x.endsWith("。") || "；".equals(y)) {
                            return;
                        }
                        send("！");
                        char quote = '"';
                        String text = "he said \\"hi\\"";
                        I18nService.tr("含 " + quote + " 引号");
                    }
                }
                """;

        I18nSourceScanner.ScanResult result = scan("D.java", source);

        assertEquals(List.of("7=！"), describe(I18nSourceScanner.CallKind.BARE_PUNCTUATION, result));
        assertEquals(List.of("3=：", "10=<dynamic>"), describe(I18nSourceScanner.CallKind.TR, result));
        assertTrue(result.literals().contains("he said \"hi\""));
    }

    @Test
    @DisplayName("实参里的嵌套括号与字符串内的括号不截断实参；String.format 与 formatted 的模板按各自规则取键")
    void nestedParenthesesInsideArguments() throws IOException {
        String source = """
                class E {
                    void m(Object v) {
                        I18nService.tr("键 {}", fn(1, "(") + list.get(0));
                        String.format(I18nService.tr("模板 %s"), v);
                        String.format("模板 %s", v);
                        "格式 %d".formatted(1);
                        SkillResult.success("成功 {}", v);
                        SkillResultFormatter.skipped("跳过");
                    }
                }
                """;

        I18nSourceScanner.ScanResult result = scan("E.java", source);

        assertEquals(List.of("3=键 {}", "4=模板 %s"), describe(I18nSourceScanner.CallKind.TR, result));
        assertEquals(List.of("4=<dynamic>", "5=模板 %s", "6=格式 %d"), describe(I18nSourceScanner.CallKind.FORMAT, result));
        assertEquals(List.of("7=成功 {}", "8=跳过"), describe(I18nSourceScanner.CallKind.SKILL_RESULT, result));
    }
}
