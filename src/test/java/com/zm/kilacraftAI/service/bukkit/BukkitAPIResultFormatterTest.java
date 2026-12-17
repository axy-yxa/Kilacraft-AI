package com.zm.kilacraftAI.service.bukkit;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.service.translate.ItemTranslator;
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

    @BeforeEach
    void setUp() {
        KilacraftAI plugin = mock(KilacraftAI.class);
        when(plugin.getLogger()).thenReturn(Logger.getLogger("test"));
        pluginStatic = mockStatic(KilacraftAI.class);
        pluginStatic.when(KilacraftAI::getInstance).thenReturn(plugin);
    }

    @AfterEach
    void tearDown() {
        pluginStatic.close();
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
    @DisplayName("对照表收录的新版姿势按界面语言显示中文")
    void tableCoveredPoseShowsChinese() {
        KilacraftAI plugin = KilacraftAI.getInstance();
        when(plugin.getResource("internal/translate/poses_CN.yml")).thenReturn(
                new ByteArrayInputStream("CROAKING: 鸣叫\nSNIFFING: 嗅探\n".getBytes(StandardCharsets.UTF_8)));
        new ItemTranslator().loadTranslationTable();

        assertEquals("鸣叫", BukkitAPIResultFormatter.formatUnknownPose("CROAKING"));
        assertEquals("嗅探", BukkitAPIResultFormatter.formatUnknownPose("SNIFFING"));
    }
}
