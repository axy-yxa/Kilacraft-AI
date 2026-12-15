package com.zm.kilacraftAI.i18n;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link I18nService#getCurrentTimeString()} 单元测试。
 *
 * <p>验证返回纯时间值（无「当前时间：/Current time: 」前缀），标签由调用方自行追加。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-05
 */
class I18nServiceTest {

    private static final Pattern TIME_PATTERN = Pattern.compile("\\d{4}[-年]\\d{1,2}[-月]\\d{1,2}日? \\d{2}:\\d{2} .*");

    @Test
    @DisplayName("getCurrentTimeString 返回纯时间值，不含前缀标签")
    void getCurrentTimeStringReturnsPureValueWithoutPrefix() {
        String time = I18nService.getCurrentTimeString();
        assertNotNull(time);
        assertFalse(time.startsWith("当前时间"), "不应含中文前缀: " + time);
        assertFalse(time.toLowerCase().startsWith("current time"), "不应含英文前缀: " + time);
        assertTrue(TIME_PATTERN.matcher(time).matches(), "应为纯时间格式: " + time);
    }
}
