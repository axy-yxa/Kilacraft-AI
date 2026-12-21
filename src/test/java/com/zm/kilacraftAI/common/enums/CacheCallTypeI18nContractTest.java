package com.zm.kilacraftAI.common.enums;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * CacheCallTypeEnum 三处 i18n 同步契约测试——防漂移（新增枚举值必须同步
 * language.yml / i18n/en/language.yml 的 commands.cache-type-names ordinal 列表
 * 与 messages_en.yml 的 displayName key，缺一处即此处红灯）。
 *
 * @author Zm_Mmm
 * @since 2026-08-18
 */
class CacheCallTypeI18nContractTest {

    @Test
    void ordinalListsMatchEnumSize() {
        YamlConfiguration zh = YamlConfiguration.loadConfiguration(new File("src/main/resources/language.yml"));
        YamlConfiguration en = YamlConfiguration.loadConfiguration(new File("src/main/resources/i18n/en/language.yml"));
        int expected = CacheCallTypeEnum.values().length;
        assertEquals(expected, zh.getStringList("commands.cache-type-names").size(),
                "language.yml cache-type-names 数量与枚举不一致（缺同步）");
        assertEquals(expected, en.getStringList("commands.cache-type-names").size(),
                "i18n/en/language.yml cache-type-names 数量与枚举不一致（缺同步）");
    }

    @Test
    void everyDisplayNameHasEnTranslationKey() throws Exception {
        String messages = Files.readString(Path.of("src/main/resources/i18n/messages_en.yml"), StandardCharsets.UTF_8);
        for (CacheCallTypeEnum type : CacheCallTypeEnum.values()) {
            assertTrue(messages.contains("\"" + type.getDisplayName() + "\":"),
                    "messages_en.yml 缺少场景标签 key: " + type.getDisplayName());
        }
    }
}
