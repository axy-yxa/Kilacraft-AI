package com.zm.kilacraftAI.config;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.util.ConfigResourceUtil;
import com.zm.kilacraftAI.i18n.LanguageRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link PersonalitiesConfigManager} 的行为契约：人格以 id 为身份、显示名为别名，两种写法指向同一段历史；
 * 外部覆盖写在基础路径上；显示名重复时后者被忽略；id 与显示名不做任何归一化；内置提示词文本与改造前一致。
 *
 * @author Zm_Mmm
 * @since 2026-12-21
 */
class PersonalitiesConfigManagerTest {

    private static final String ZH_COMMON = "你是一个 Minecraft 游戏的 NPC，需要满足玩家的常见要求。";
    private static final String EN_COMMON = "You are an NPC in a Minecraft game, responding to players' common requests.";

    @TempDir
    Path dataDir;

    @AfterEach
    void reset() {
        LanguageRegistry.configure("zh");
        ConfigResourceUtil.invalidateCatalogs();
    }

    private KilacraftAI plugin(String overlay) throws IOException {
        if (overlay != null) {
            Files.writeString(dataDir.resolve("personalities.yml"), overlay, StandardCharsets.UTF_8);
        }
        KilacraftAI plugin = mock(KilacraftAI.class);
        when(plugin.getDataFolder()).thenReturn(dataDir.toFile());
        return plugin;
    }

    @Test
    @DisplayName("中文：内置人格可用 id 或显示名引用，提示词文本与改造前一致，提示清单写作 id (显示名)")
    void builtInPersonalitiesResolveByIdAndName() throws IOException {
        LanguageRegistry.configure("zh");
        PersonalitiesConfigManager manager = new PersonalitiesConfigManager(plugin(null));

        assertEquals(List.of("strict_teacher", "adventure_partner", "librarian", "shrewd_merchant"), List.copyOf(manager.getAllPersonalities()));
        assertEquals("strict_teacher", manager.resolveId("strict_teacher"));
        assertEquals("strict_teacher", manager.resolveId("严厉教师"));
        assertNull(manager.resolveId("严格教师"), "写错的名字解析不到");
        assertNull(manager.resolveId("Strict Teacher"), "中文模式下英文名不是别名");
        assertEquals(ZH_COMMON + """

                你是一位严厉的 Minecraft 教师，正在教导玩家。
                你对学生的要求很高，说话简洁直接，但会耐心解答问题。
                专注于教授游戏机制、红石电路和建筑技巧。
                """, manager.getPersonalityPrompt("strict_teacher"));
        assertEquals("strict_teacher (严厉教师), adventure_partner (冒险伙伴), librarian (图书管理员), shrewd_merchant (奸商)", manager.describeAll());
    }

    @Test
    @DisplayName("英文：内置人格的显示名来自 catalog，带空格的显示名不再是唯一可用的写法，id 照常可用")
    void englishNamesComeFromCatalog() throws IOException {
        LanguageRegistry.configure("en");
        PersonalitiesConfigManager manager = new PersonalitiesConfigManager(plugin(null));

        assertEquals("Strict Teacher", manager.getDisplayName("strict_teacher"));
        assertEquals("strict_teacher", manager.resolveId("Strict Teacher"));
        assertEquals("strict_teacher", manager.resolveId("strict_teacher"));
        assertNull(manager.resolveId("严厉教师"), "英文模式下中文名不是别名");
        assertTrue(manager.getPersonalityPrompt("librarian").startsWith(EN_COMMON + "\nYou are a knowledgeable librarian"));
    }

    @Test
    @DisplayName("稀疏覆盖只改提示词时显示名仍来自基线或 catalog；改显示名后新旧两种写法都能命中同一个 id")
    void overrideKeepsIdentityStable() throws IOException {
        LanguageRegistry.configure("zh");
        PersonalitiesConfigManager manager = new PersonalitiesConfigManager(plugin("""
                personalities:
                  strict_teacher:
                    prompt: "改过的提示词"
                  adventure_partner:
                    name: 严师
                """));

        assertEquals("严厉教师", manager.getDisplayName("strict_teacher"));
        assertEquals(ZH_COMMON + "\n改过的提示词", manager.getPersonalityPrompt("strict_teacher"));
        assertEquals("严师", manager.getDisplayName("adventure_partner"));
        assertEquals("adventure_partner", manager.resolveId("严师"));
        assertEquals("adventure_partner", manager.resolveId("adventure_partner"));
    }

    @Test
    @DisplayName("自定义人格：id 就是显示名；没写 name 时以 id 作为显示名；含点号的名称正常加载")
    void customPersonalitiesUseTheirNameAsId() throws IOException {
        PersonalitiesConfigManager manager = new PersonalitiesConfigManager(plugin("""
                personalities:
                  狐狸:
                    name: 狐狸
                    prompt: "你是狐狸"
                  无名氏:
                    prompt: "没有写 name"
                  Mr.Fox:
                    name: Mr.Fox
                    prompt: "名字带点"
                  Fox King:
                    name: Fox King
                    prompt: "名字带空格"
                """));

        assertEquals("狐狸", manager.resolveId("狐狸"));
        assertEquals(ZH_COMMON + "\n你是狐狸", manager.getPersonalityPrompt("狐狸"));
        assertEquals("无名氏", manager.getDisplayName("无名氏"));
        assertEquals("Mr.Fox", manager.resolveId("Mr.Fox"));
        assertEquals("Fox King", manager.resolveId("Fox King"));
        assertTrue(manager.describeAll().contains("Fox King (Fox King)"));
    }

    @Test
    @DisplayName("显示名重复：后者整个被忽略，按名字引用没有歧义；没有提示词的条目被跳过")
    void duplicateDisplayNamesKeepTheFirst() throws IOException {
        PersonalitiesConfigManager manager = new PersonalitiesConfigManager(plugin("""
                personalities:
                  first:
                    name: 同名
                    prompt: "先出现"
                  second:
                    name: 同名
                    prompt: "后出现"
                  empty:
                    name: 空壳
                    prompt: ""
                """));

        assertEquals("first", manager.resolveId("同名"));
        assertEquals(ZH_COMMON + "\n先出现", manager.getPersonalityPrompt("first"));
        assertNull(manager.resolveId("second"), "显示名重复的后者不加载");
        assertNull(manager.resolveId("empty"));
        assertFalse(manager.getAllPersonalities().containsAll(List.of("second", "empty")));
    }

    @Test
    @DisplayName("id 与显示名精确匹配：不做 trim、不改大小写")
    void tokensAreNeverNormalized() throws IOException {
        PersonalitiesConfigManager manager = new PersonalitiesConfigManager(plugin(null));

        assertNull(manager.resolveId(" strict_teacher"));
        assertNull(manager.resolveId("strict_teacher "));
        assertNull(manager.resolveId("STRICT_TEACHER"));
        assertNull(manager.resolveId(null));
    }
}
