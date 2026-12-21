package com.zm.kilacraftAI.config;

import com.zm.kilacraftAI.common.util.ConfigResourceUtil;
import com.zm.kilacraftAI.i18n.LanguageRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link PersonalityConverter} 的转换规则：未改动的内置人格丢弃、改过的内置人格写成 id 下的 prompt、自定义人格以原名作 id、
 * {@code common_prompt} 不同才保留；比较只看内容，不看换行风格与首尾空白；英文服只读 {@code personalities_en.yml}；
 * 产物能被 3.0.0 的合并链正确读回；旧文件缺失、为空或损坏时不生成文件。
 *
 * @author Zm_Mmm
 * @since 2026-12-21
 */
class PersonalityConverterTest {

    private static final Path FIXTURES = Path.of("src/test/resources/fixtures/v2.3.0");
    private static final ClassLoader LOADER = PersonalityConverterTest.class.getClassLoader();
    private static final String FILE = "personalities.yml";

    @TempDir
    Path temp;

    private Path archive;

    private Path staging;

    @BeforeEach
    void setUp() throws IOException {
        archive = Files.createDirectories(temp.resolve("archive"));
        staging = Files.createDirectories(temp.resolve("staging"));
    }

    @AfterEach
    void reset() {
        LanguageRegistry.configure("zh");
        ConfigResourceUtil.invalidateCatalogs();
    }

    /**
     * 摆出一份旧安装的语言文件（统一成 LF，便于按行改写）
     */
    private void install(String file, String content) throws IOException {
        Path target = archive.resolve(file);
        Files.createDirectories(target.getParent());
        Files.writeString(target, content.replace("\r\n", "\n"), StandardCharsets.UTF_8);
    }

    private static String fixture(String file) throws IOException {
        return Files.readString(FIXTURES.resolve(file), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    /**
     * 旧安装的 {@code settings.language}
     */
    private void language(String code) throws IOException {
        Files.writeString(archive.resolve("config.yml"), "settings:\n  language: " + code + "\n", StandardCharsets.UTF_8);
    }

    private String converted() throws IOException {
        Path file = staging.resolve(FILE);
        return Files.exists(file) ? Files.readString(file, StandardCharsets.UTF_8) : null;
    }

    /**
     * 按 3.0.0 的合并链（当前语言）读回 staging 的结果：staging 充当数据目录
     */
    private Object mergedValue(String... path) throws IOException {
        Object current = ConfigResourceUtil.loadMergedMap(LOADER, staging, FILE);
        for (String segment : path) {
            current = ((Map<?, ?>) current).get(segment);
        }
        return current;
    }

    @Test
    @DisplayName("中文服默认文件：四个内置人格与 common_prompt 都没改，不生成文件")
    void unchangedChineseInstallProducesNoFile() throws IOException {
        install(FILE, fixture(FILE));

        List<String> notes = new PersonalityConverter(LOADER).apply(2, archive, staging);

        assertTrue(notes.isEmpty(), String.join("\n", notes));
        assertNull(converted());
    }

    @Test
    @DisplayName("比较只看内容：CRLF 换行、|- 块、单引号写法的同一段文字都算未改动")
    void comparisonIgnoresLineEndingsAndBlockStyle() throws IOException {
        String rewritten = fixture(FILE).replace("严厉教师: |", "严厉教师: |-").replace("common_prompt: \"你是一个 Minecraft 游戏的 NPC，需要满足玩家的常见要求。\"", "common_prompt: '你是一个 Minecraft 游戏的 NPC，需要满足玩家的常见要求。'");
        Files.write(archive.resolve(FILE), rewritten.replace("\n", "\r\n").getBytes(StandardCharsets.UTF_8));

        List<String> notes = new PersonalityConverter(LOADER).apply(2, archive, staging);

        assertTrue(notes.isEmpty(), String.join("\n", notes));
        assertNull(converted());
    }

    @Test
    @DisplayName("中文服改过一个内置人格、加了一个自定义人格、改过 common_prompt：只保留这三类，其余走 JAR")
    void chineseInstallKeepsOnlyWhatChanged() throws IOException {
        install(FILE, fixture(FILE).replace("你是一位严厉的 Minecraft 教师，正在教导玩家。", "你是一位温柔的教师。").replace("common_prompt: \"你是一个 Minecraft 游戏的 NPC，需要满足玩家的常见要求。\"", "common_prompt: \"自定义公共提示词\"") + "\n狐狸: |\n  你是一只狐狸。\n");

        List<String> notes = new PersonalityConverter(LOADER).apply(2, archive, staging);

        String report = String.join("\n", notes);
        assertTrue(report.contains("自定义人格 1 个（狐狸）"), report);
        assertTrue(report.contains("严厉教师"), report);
        assertTrue(report.contains("common_prompt"), report);
        String file = converted();
        assertTrue(file.startsWith("# "), file);
        assertFalse(file.contains("冒险伙伴"), "未改动的内置人格不应出现在稀疏文件里: " + file);
        assertTrue(String.valueOf(mergedValue("personalities", "strict_teacher", "prompt")).startsWith("你是一位温柔的教师。"));
        assertEquals("严厉教师", mergedValue("personalities", "strict_teacher", "name"), "改过的内置人格只覆盖 prompt，显示名仍来自 JAR");
        assertEquals("狐狸", mergedValue("personalities", "狐狸", "name"));
        assertEquals("你是一只狐狸。", String.valueOf(mergedValue("personalities", "狐狸", "prompt")).strip());
        assertEquals("自定义公共提示词", mergedValue("common_prompt"));
        assertEquals("冒险伙伴", mergedValue("personalities", "adventure_partner", "name"), "未改动的内置人格仍来自 JAR");
    }

    @Test
    @DisplayName("英文服只读 personalities_en.yml：自定义人格以原名保留；并存的中文文件当时不活跃，不参与转换")
    void englishInstallReadsOnlyTheEnglishFile() throws IOException {
        language("en");
        install("personalities_en.yml", fixture("personalities_en.yml") + "\nFox: |\n  You are a fox living in the taiga.\n");
        install(FILE, fixture(FILE) + "\n狼: |\n  你是一只狼。\n");
        LanguageRegistry.configure("en");

        List<String> notes = new PersonalityConverter(LOADER).apply(2, archive, staging);

        String report = String.join("\n", notes);
        assertTrue(report.contains("自定义人格 1 个（Fox）"), report);
        String file = converted();
        assertFalse(file.contains("狼"), "中文文件在英文服不活跃: " + file);
        assertEquals("Fox", mergedValue("personalities", "Fox", "name"));
        assertEquals("You are a fox living in the taiga.", String.valueOf(mergedValue("personalities", "Fox", "prompt")).strip());
        assertEquals("Librarian", mergedValue("personalities", "librarian", "name"), "内置人格的显示名来自英文 catalog");
        // 2.3.0 出厂的英文内置提示词带 {player}，与 3.0.0 的文本不同，按「改过」折算成 id 下的 prompt
        assertTrue(String.valueOf(mergedValue("personalities", "strict_teacher", "prompt")).contains("{player}"));
        assertTrue(report.contains("Strict Teacher"), report);
    }

    @Test
    @DisplayName("自定义人格恰好叫内置 id：以原名作 id 后正好替换内置条目")
    void customNamedLikeABuiltInIdReplacesTheBuiltIn() throws IOException {
        install(FILE, fixture(FILE) + "\nstrict_teacher: |\n  我是服主自己写的教师。\n");

        new PersonalityConverter(LOADER).apply(2, archive, staging);

        assertEquals("strict_teacher", mergedValue("personalities", "strict_teacher", "name"));
        assertEquals("我是服主自己写的教师。", String.valueOf(mergedValue("personalities", "strict_teacher", "prompt")).strip());
    }

    @Test
    @DisplayName("2.x 本就不加载的条目不保留：空提示词、嵌套映射；其余条目照常")
    void entriesThatNeverLoadedAreNotKept() throws IOException {
        install(FILE, """
                common_prompt: "自定义公共提示词"
                狐狸: |
                  你是一只狐狸。
                空的: ""
                嵌套:
                  name: 不是文本
                  prompt: 2.x 读不到
                """);

        List<String> notes = new PersonalityConverter(LOADER).apply(2, archive, staging);

        assertTrue(String.join("\n", notes).contains("自定义人格 1 个（狐狸）"));
        assertEquals("狐狸", mergedValue("personalities", "狐狸", "name"));
        assertEquals("自定义公共提示词", mergedValue("common_prompt"));
        assertNull(mergedValue("personalities", "空的"));
        assertNull(mergedValue("personalities", "嵌套"));
    }

    @Test
    @DisplayName("旧文件缺失、为空或无法解析时不生成文件，也不抛异常；英文服没有 personalities_en.yml 时不读中文文件")
    void missingOrBrokenLegacyFileProducesNothing() throws IOException {
        assertTrue(new PersonalityConverter(LOADER).apply(2, archive, staging).isEmpty());

        language("en");
        install(FILE, fixture(FILE));
        assertTrue(new PersonalityConverter(LOADER).apply(2, archive, staging).isEmpty());

        install("personalities_en.yml", "");
        assertTrue(new PersonalityConverter(LOADER).apply(2, archive, staging).isEmpty());

        install("personalities_en.yml", "Strict Teacher: [\n  未闭合");
        assertTrue(new PersonalityConverter(LOADER).apply(2, archive, staging).isEmpty());
        assertNull(converted());
    }
}
