package com.zm.kilacraftAI.service.bukkit;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.i18n.I18nService;
import com.zm.kilacraftAI.service.translate.ItemTranslator;
import org.bukkit.entity.Pose;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/**
 * 姿势显示的国际化回退链：编译基线（1.16.5）之外的姿势常量按界面语言显示，
 * 中文环境查内置对照表、英文环境显示英文，任何情况下都不出现 null。
 *
 * @author Zm_Mmm
 * @since 2026-12-17
 */
class BukkitAPIResultFormatterTest {

    private MockedStatic<KilacraftAI> pluginStatic;
    private KilacraftAI plugin;

    @BeforeEach
    void setUp() {
        plugin = mock(KilacraftAI.class);
        when(plugin.getLogger()).thenReturn(Logger.getLogger("test"));
        pluginStatic = mockStatic(KilacraftAI.class);
        pluginStatic.when(KilacraftAI::getInstance).thenReturn(plugin);
        // 不打桩 getI18nService → 返回 null → I18nService.isZh() 默认为 true，即「中文环境」
    }

    @AfterEach
    void tearDown() {
        pluginStatic.close();
    }

    /** 切到英文环境：isZh() 与 tr() 都经 plugin.getI18nService() 取值；tr 不翻译、只把参数填进 {} */
    private void useEnglish() {
        I18nService english = mock(I18nService.class);
        when(english.isChinese()).thenReturn(false);
        // 可变参数在 Mockito 里是展开的：第 0 个是模板，其余依次是参数
        when(english.t(anyString(), any(Object[].class))).thenAnswer(inv -> {
            String out = inv.getArgument(0);
            for (int i = 1; i < inv.getArguments().length; i++) {
                out = out.replaceFirst("\\{\\}", java.util.regex.Matcher.quoteReplacement(String.valueOf(inv.getArguments()[i])));
            }
            return out;
        });
        when(plugin.getI18nService()).thenReturn(english);
    }

    /** 加载一份只含给定条目的姿势对照表；物品表显式给空，避免打 ERROR 日志 */
    private void loadPoseTable(String yaml) {
        when(plugin.getResource("internal/translate/items_CN.yml")).thenReturn(
                new ByteArrayInputStream("".getBytes(StandardCharsets.UTF_8)));
        when(plugin.getResource("internal/translate/poses_CN.yml")).thenReturn(
                new ByteArrayInputStream(yaml.getBytes(StandardCharsets.UTF_8)));
        new ItemTranslator().loadTranslationTable();
    }

    @Test
    @DisplayName("枚举名美化：下划线转空格并首字母大写")
    void prettifyEnumName() {
        assertEquals("Croaking", BukkitAPIResultFormatter.prettifyEnumName("CROAKING"));
        assertEquals("Using tongue", BukkitAPIResultFormatter.prettifyEnumName("USING_TONGUE"));
        assertEquals("Dying", BukkitAPIResultFormatter.prettifyEnumName("DYING"));
    }

    @Test
    @DisplayName("姿势为 null 时显示「未知」，不出现 null 字样")
    void nullPoseShowsUnknown() {
        String displayed = BukkitAPIResultFormatter.formatPose(null);
        assertTrue(displayed.contains("未知"));
        assertFalse(displayed.contains("null"));
    }

    @Test
    @DisplayName("对照表未收录的姿势回退为美化后的枚举名")
    void unknownPoseFallsBackToPrettifiedName() {
        // 空翻译表：只构造不加载，表格为空
        new ItemTranslator();
        assertEquals("Croaking", BukkitAPIResultFormatter.formatUnknownPose("CROAKING"));
    }

    @Test
    @DisplayName("中文环境：对照表收录的新版姿势显示中文")
    void tableCoveredPoseShowsChinese() {
        loadPoseTable("CROAKING: 鸣叫\nSNIFFING: 嗅探\n");

        assertEquals("鸣叫", BukkitAPIResultFormatter.formatUnknownPose("CROAKING"));
        assertEquals("嗅探", BukkitAPIResultFormatter.formatUnknownPose("SNIFFING"));
    }

    @Test
    @DisplayName("英文环境：对照表里有也不出中文，显示英文")
    void englishServerNeverShowsChineseEvenIfTableHasIt() {
        useEnglish();
        loadPoseTable("CROAKING: 鸣叫\nSNIFFING: 嗅探\n");

        assertEquals("Croaking", BukkitAPIResultFormatter.formatUnknownPose("CROAKING"));
        assertEquals("Sniffing", BukkitAPIResultFormatter.formatUnknownPose("SNIFFING"));
    }

    @Test
    @DisplayName("英文环境：编译期已知的姿势显示原有英文译名（模板本身的翻译由 i18n 体系负责）")
    void englishServerKeepsCuratedEnglishNames() {
        useEnglish();

        assertTrue(BukkitAPIResultFormatter.formatPose(Pose.FALL_FLYING).endsWith("Elytra flying"));
        assertTrue(BukkitAPIResultFormatter.formatPose(Pose.DYING).endsWith("Dead"));
    }
}
