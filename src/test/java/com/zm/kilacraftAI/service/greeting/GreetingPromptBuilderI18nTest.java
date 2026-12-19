package com.zm.kilacraftAI.service.greeting;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.enums.ServerEventTypeEnum;
import com.zm.kilacraftAI.config.ConfigManager;
import com.zm.kilacraftAI.i18n.I18nService;
import com.zm.kilacraftAI.model.event.ServerEvent;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/**
 * 英文环境下问候提示词里的事件摘要不夹中文：用出厂翻译表把插件切到英文，逐个事件类型生成摘要。
 *
 * <p>摘要的主语是「你」，经 {@code I18nService.tr} 翻译；没登记的键会原样留在英文提示词里。</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-19
 */
class GreetingPromptBuilderI18nTest {

    private static final Pattern CJK = Pattern.compile("[\\u4e00-\\u9fff]");
    /**
     * 全角标点与 CJK 标点区：英文输出里出现即是没翻译
     */
    private static final Pattern FULLWIDTH = Pattern.compile("[\\u3000-\\u303f\\uff00-\\uffef]");

    private MockedStatic<KilacraftAI> pluginStatic;

    private void useEnglishWithShippedTable(Path dataFolder) throws Exception {
        KilacraftAI plugin = mock(KilacraftAI.class);
        Logger quiet = Logger.getLogger("greeting-i18n-test");
        quiet.setLevel(Level.OFF);
        when(plugin.getLogger()).thenReturn(quiet);
        ConfigManager config = mock(ConfigManager.class);
        when(config.getLanguage()).thenReturn("en");
        when(plugin.getConfigManager()).thenReturn(config);
        Path i18nDir = dataFolder.resolve("i18n");
        Files.createDirectories(i18nDir);
        Files.copy(Path.of("src/main/resources/i18n/messages_en.yml"), i18nDir.resolve("messages_en.yml"));
        when(plugin.getDataFolder()).thenReturn(dataFolder.toFile());

        pluginStatic = mockStatic(KilacraftAI.class);
        pluginStatic.when(KilacraftAI::getInstance).thenReturn(plugin);
        I18nService i18n = new I18nService(plugin);
        i18n.load();
        when(plugin.getI18nService()).thenReturn(i18n);
    }

    private void close() {
        if (pluginStatic != null) {
            pluginStatic.close();
        }
    }

    private ServerEvent event(ServerEventTypeEnum type, String data) {
        return ServerEvent.builder().eventType(type).data(data).createdAt(System.currentTimeMillis()).build();
    }

    @Test
    @DisplayName("英文环境：每种事件类型的摘要都没有中文")
    void everyEventTypeSummarizesWithoutChinese(@TempDir Path dataFolder) throws Exception {
        useEnglishWithShippedTable(dataFolder);
        try {
            GreetingPromptBuilder builder = new GreetingPromptBuilder();
            List<String> leaks = new ArrayList<>();
            for (ServerEventTypeEnum type : ServerEventTypeEnum.values()) {
                for (String data : new String[]{"fall", ""}) {
                    // 两个公开入口都经 summarizeEvent：亮点回顾与离线事件
                    for (String text : List.of(builder.buildHighlightsSection(List.of(event(type, data))),
                            builder.buildOfflineEventsSection(List.of(event(type, data)), 0, "Tester"))) {
                        if (CJK.matcher(text).find() || FULLWIDTH.matcher(text).find()) {
                            leaks.add(type + " [" + data + "] → " + text.replace("\n", "\\n"));
                        }
                    }
                }
            }
            assertTrue(leaks.isEmpty(), "英文环境的摘要里有没翻译的中文或全角标点：\n" + String.join("\n", leaks));
        } finally {
            close();
        }
    }

    @Test
    @DisplayName("英文环境：自己的事件以 You 为主语，所有格与被动语态读得通，标点是半角的")
    void ownEventsAddressThePlayerAsYou(@TempDir Path dataFolder) throws Exception {
        useEnglishWithShippedTable(dataFolder);
        try {
            GreetingPromptBuilder builder = new GreetingPromptBuilder();
            String highlights = builder.buildHighlightsSection(List.of(
                    event(ServerEventTypeEnum.PLAYER_DEATH, "fall"),
                    event(ServerEventTypeEnum.MARKET_ITEM_SOLD, "Diamond"),
                    event(ServerEventTypeEnum.PLAYER_TOOL_BREAK, "DIAMOND_PICKAXE"),
                    event(ServerEventTypeEnum.PLAYER_LIGHTNING_STRIKE, ""),
                    event(ServerEventTypeEnum.PLAYER_USE_TOTEM, "FIRE")));
            assertTrue(highlights.contains("You died once (fall)"), highlights);
            assertTrue(highlights.contains("You had a listed item sold (Diamond)"), highlights);
            assertTrue(highlights.contains("You had a tool break: Diamond Pickaxe"), highlights);
            assertTrue(highlights.contains("You got struck by lightning"), highlights);
            assertTrue(highlights.contains("You activated a Totem of Undying (Fire)"), highlights);
            assertTrue(highlights.contains(", You had a listed item sold (Diamond)"), "多条摘要之间应是半角逗号: " + highlights);
            assertFalse(highlights.contains("You's "), "所有格不能套在 You 上: " + highlights);
            assertFalse(CJK.matcher(highlights).find() || FULLWIDTH.matcher(highlights).find(), highlights);
        } finally {
            close();
        }
    }

    @Test
    @DisplayName("中文环境：全角标点与拼接方式都不变")
    void chineseModeKeepsFullWidthPunctuation() {
        GreetingPromptBuilder builder = new GreetingPromptBuilder();
        String highlights = builder.buildHighlightsSection(List.of(
                event(ServerEventTypeEnum.PLAYER_DEATH, "fall"),
                event(ServerEventTypeEnum.MARKET_ITEM_SOLD, "Diamond"),
                event(ServerEventTypeEnum.PLAYER_USE_TOTEM, "FIRE")));
        assertTrue(highlights.contains("你挂了 1 次（fall）"), highlights);
        assertTrue(highlights.contains("你上架的商品已卖出（Diamond）"), highlights);
        assertTrue(highlights.contains("你触发了不死图腾（火焰）"), highlights);
        assertTrue(highlights.contains("），"), highlights);
        assertTrue(builder.buildOfflineEventsSection(List.of(event(ServerEventTypeEnum.PLAYER_DEATH, "lava")), 0, "Tester")
                .contains("你挂了 1 次（lava）"));
    }
}
