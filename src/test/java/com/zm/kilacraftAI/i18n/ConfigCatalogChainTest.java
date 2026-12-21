package com.zm.kilacraftAI.i18n;

import com.zm.kilacraftAI.common.util.ConfigResourceUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 非英文目标语言下的 catalog 合并链：先叠英文再叠当前语言，新语言只翻译一部分条目也能完整可用。
 *
 * @author Zm_Mmm
 * @since 2026-12-21
 */
class ConfigCatalogChainTest {

    @TempDir
    Path temp;

    @AfterEach
    void reset() {
        LanguageRegistry.resetForTest();
        ConfigResourceUtil.invalidateCatalogs();
    }

    private void write(String relative, String content) throws IOException {
        Path target = temp.resolve(relative);
        Files.createDirectories(target.getParent());
        Files.writeString(target, content, StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("非英文目标语言：先叠英文再叠当前语言，缺失的条目回退英文，再缺失回退基线")
    void thirdLanguageFallsBackToEnglishThenBase() throws IOException {
        write("demo.yml", """
                a: 中A
                b: 中B
                nested:
                  x: 中X
                """);
        write("i18n/en/demo.yml", """
                a: enA
                b: enB
                nested:
                  x: enX
                """);
        write("i18n/ru/demo.yml", "a: ruA\n");
        LanguageRegistry.registerForTest(new LanguageProfile("ru", false, EnglishTextProcessor::new, LanguageRegistry.LANGUAGE_DIRECTIVE_EN, "internal/vocabulary/en/", true, false, LanguageProfile.UpdateSource.GITHUB));

        try (URLClassLoader loader = new URLClassLoader(new URL[]{temp.toUri().toURL()}, null)) {
            LanguageRegistry.configure("ru");
            Map<String, Object> merged = ConfigResourceUtil.loadMergedMap(loader, temp.resolve("data"), "demo.yml");

            assertEquals("ruA", merged.get("a"));
            assertEquals("enB", merged.get("b"));
            assertEquals("enX", ((Map<?, ?>) merged.get("nested")).get("x"));
        }
    }

    @Test
    @DisplayName("整文件选择的文本：源语言改读基线、catalog 返回 null；其他语言读 catalog 里的同名文件，缺失回退英文")
    void wholeFileTextFollowsTheCatalogWithEnglishFallback() {
        ClassLoader loader = getClass().getClassLoader();
        String english = ConfigResourceUtil.readResourceText(loader, "i18n/en/commands.md");
        String chinese = ConfigResourceUtil.readResourceText(loader, "commands/commands.md");

        LanguageRegistry.configure("zh");
        assertNull(ConfigResourceUtil.loadCatalogText(loader, "commands.md"), "源语言没有 catalog");
        assertEquals(chinese, ConfigResourceUtil.readResourceText(loader, "commands/commands.md"));

        LanguageRegistry.configure("en");
        assertEquals(english, ConfigResourceUtil.loadCatalogText(loader, "commands.md"));

        LanguageRegistry.registerForTest(new LanguageProfile("ru", false, EnglishTextProcessor::new, LanguageRegistry.LANGUAGE_DIRECTIVE_EN, "internal/vocabulary/en/", true, false, LanguageProfile.UpdateSource.GITHUB));
        LanguageRegistry.configure("ru");
        assertEquals(english, ConfigResourceUtil.loadCatalogText(loader, "commands.md"), "没有 ru 的 catalog 时回退英文");
        assertNull(ConfigResourceUtil.loadCatalogText(loader, "missing.md"));
        assertNull(ConfigResourceUtil.readResourceText(loader, "commands/missing.md"));
    }
}
