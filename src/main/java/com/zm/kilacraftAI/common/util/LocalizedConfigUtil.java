package com.zm.kilacraftAI.common.util;

import com.zm.kilacraftAI.i18n.LanguageRegistry;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 配置字段的语言后缀读取：按当前 {@link LanguageRegistry} 的 profile 依次尝试
 * {@code key_<lang>} → {@code key_en} → 基础 key。
 *
 * @author Zm_Mmm
 * @since 2026-12-20
 */
public final class LocalizedConfigUtil {

    private LocalizedConfigUtil() {
    }

    public static String getString(FileConfiguration config, String baseKey, String fallbackDefault) {
        if (config == null) {
            return fallbackDefault;
        }
        for (String suffix : LanguageRegistry.current().keySuffixes()) {
            if (suffix.isEmpty()) {
                break;
            }
            String value = config.getString(baseKey + suffix, "");
            if (value != null && !value.isEmpty()) {
                return value;
            }
        }
        String value = config.getString(baseKey, "");
        return value != null && !value.isEmpty() ? value : fallbackDefault;
    }

    public static List<String> getStringList(FileConfiguration config, String baseKey) {
        if (config == null) {
            return Collections.emptyList();
        }
        for (String suffix : LanguageRegistry.current().keySuffixes()) {
            if (suffix.isEmpty()) {
                break;
            }
            List<String> value = config.getStringList(baseKey + suffix);
            if (!value.isEmpty()) {
                return value;
            }
        }
        return config.getStringList(baseKey);
    }

    /**
     * 从已按后缀分组的映射取值：先自身语言后缀，再回退英文，最后基础值。
     */
    public static String getFromSuffixMap(Map<String, String> values, String fallbackDefault) {
        if (values == null || values.isEmpty()) {
            return fallbackDefault;
        }
        for (String suffix : LanguageRegistry.current().keySuffixes()) {
            if (suffix.isEmpty()) {
                break;
            }
            String value = values.get(suffix);
            if (value != null && !value.isEmpty()) {
                return value;
            }
        }
        String base = values.get("");
        return base != null && !base.isEmpty() ? base : fallbackDefault;
    }
}
