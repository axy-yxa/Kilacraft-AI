package com.zm.kilacraftAI.skills.framework;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link SkillEntityHelper} 参数提取与类型转换单元测试。
 */
class SkillEntityHelperTest {

    private static SkillContext ctx(Map<String, String> entities) {
        return new SkillContext(null, "act", entities);
    }

    private static Map<String, String> map(Object... kv) {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1] == null ? null : String.valueOf(kv[i + 1]));
        }
        return m;
    }

    @Nested
    @DisplayName("getString（缺失返回 null）")
    class GetStringNull {

        @Test
        @DisplayName("存在且非空白 → 返回值")
        void present_returnsValue() {
            assertEquals("hello", SkillEntityHelper.getString(ctx(map("k", "hello")), "k"));
            assertEquals("hello", SkillEntityHelper.getString(map("k", "hello"), "k"));
        }

        @Test
        @DisplayName("纯空白 → 返回 null")
        void blank_returnsNull() {
            assertNull(SkillEntityHelper.getString(ctx(map("k", "   ")), "k"));
            assertNull(SkillEntityHelper.getString(ctx(map("k", "")), "k"));
        }

        @Test
        @DisplayName("缺失 → 返回 null")
        void absent_returnsNull() {
            assertNull(SkillEntityHelper.getString(ctx(new HashMap<>()), "missing"));
            assertNull(SkillEntityHelper.getString(new HashMap<>(), "missing"));
        }

        @Test
        @DisplayName("null 值 → 返回 null")
        void nullValue_returnsNull() {
            Map<String, String> m = new HashMap<>();
            m.put("k", null);
            assertNull(SkillEntityHelper.getString(m, "k"));
        }

        @Test
        @DisplayName("含前后空格的值保留原样（不 trim）")
        void surroundingSpaces_preserved() {
            assertEquals("  keep  ", SkillEntityHelper.getString(map("k", "  keep  "), "k"));
        }
    }

    @Nested
    @DisplayName("getString with default（缺失返回默认值）")
    class GetStringDefault {

        @Test
        @DisplayName("存在 → 返回值（含空白也返回）")
        void present_returnsValue() {
            assertEquals("v", SkillEntityHelper.getString(ctx(map("k", "v")), "k", "def"));
            assertEquals("  ", SkillEntityHelper.getString(map("k", "  "), "k", "def"));
        }

        @Test
        @DisplayName("缺失或空串 → 返回默认值")
        void emptyOrDefault() {
            assertEquals("def", SkillEntityHelper.getString(ctx(map("k", "")), "k", "def"));
            assertEquals("def", SkillEntityHelper.getString(ctx(new HashMap<>()), "k", "def"));
            assertEquals("def", SkillEntityHelper.getString(new HashMap<>(), "k", "def"));
        }
    }

    @Nested
    @DisplayName("getInt")
    class GetInt {

        @Test
        @DisplayName("合法整数 → 返回值（含前后空格）")
        void valid_returnsParsed() {
            assertEquals(42, SkillEntityHelper.getInt(ctx(map("k", "42")), "k", -1));
            assertEquals(-7, SkillEntityHelper.getInt(map("k", "  -7  "), "k", 0));
        }

        @Test
        @DisplayName("缺失/空白/非法 → 返回默认值")
        void invalidOrDefault() {
            assertEquals(9, SkillEntityHelper.getInt(ctx(new HashMap<>()), "k", 9));
            assertEquals(9, SkillEntityHelper.getInt(map("k", "  "), "k", 9));
            assertEquals(9, SkillEntityHelper.getInt(map("k", "abc"), "k", 9));
            assertEquals(9, SkillEntityHelper.getInt(map("k", "3.5"), "k", 9));
        }
    }

    @Nested
    @DisplayName("getIntClamped")
    class GetIntClamped {

        @Test
        @DisplayName("区间内 → 原值")
        void withinRange_unchanged() {
            assertEquals(50, SkillEntityHelper.getIntClamped(map("k", "50"), "k", 0, 1, 100));
        }

        @Test
        @DisplayName("超出上限 → 裁剪到 max")
        void aboveMax_clamped() {
            assertEquals(100, SkillEntityHelper.getIntClamped(map("k", "999"), "k", 0, 1, 100));
        }

        @Test
        @DisplayName("低于下限 → 裁剪到 min")
        void belowMin_clamped() {
            assertEquals(1, SkillEntityHelper.getIntClamped(map("k", "0"), "k", 5, 1, 100));
        }

        @Test
        @DisplayName("缺失/非法 → 返回默认值（不裁剪）")
        void invalidOrDefault_unclamped() {
            assertEquals(5, SkillEntityHelper.getIntClamped(new HashMap<>(), "k", 5, 1, 100));
            assertEquals(5, SkillEntityHelper.getIntClamped(map("k", "x"), "k", 5, 1, 100));
        }
    }

    @Nested
    @DisplayName("getLong")
    class GetLong {

        @Test
        @DisplayName("合法 long → 返回值")
        void valid_returnsParsed() {
            assertEquals(9999999999L, SkillEntityHelper.getLong(map("k", "9999999999"), "k", 0L));
        }

        @Test
        @DisplayName("非法 → 返回默认值")
        void invalidOrDefault() {
            assertEquals(-1L, SkillEntityHelper.getLong(map("k", "x"), "k", -1L));
        }
    }

    @Nested
    @DisplayName("getDouble")
    class GetDouble {

        @Test
        @DisplayName("合法小数/整数 → 返回值")
        void valid_returnsParsed() {
            assertEquals(3.14, SkillEntityHelper.getDouble(map("k", "3.14"), "k", 0.0), 0.0001);
            assertEquals(5.0, SkillEntityHelper.getDouble(map("k", "5"), "k", 0.0), 0.0001);
            assertEquals(-2.5, SkillEntityHelper.getDouble(map("k", "  -2.5 "), "k", 0.0), 0.0001);
        }

        @Test
        @DisplayName("非法 → 返回默认值")
        void invalidOrDefault() {
            assertEquals(0.1, SkillEntityHelper.getDouble(map("k", "abc"), "k", 0.1), 0.0001);
        }
    }

    @Nested
    @DisplayName("getBoolean（宽松解析）")
    class GetBoolean {

        @Test
        @DisplayName("真值集合 → true")
        void truthy() {
            assertTrue(SkillEntityHelper.getBoolean(map("k", "true"), "k", false));
            assertTrue(SkillEntityHelper.getBoolean(map("k", "TRUE"), "k", false));
            assertTrue(SkillEntityHelper.getBoolean(map("k", "1"), "k", false));
            assertTrue(SkillEntityHelper.getBoolean(map("k", "yes"), "k", false));
            assertTrue(SkillEntityHelper.getBoolean(map("k", "ON"), "k", false));
        }

        @Test
        @DisplayName("假值集合 → false")
        void falsy() {
            assertFalse(SkillEntityHelper.getBoolean(map("k", "false"), "k", true));
            assertFalse(SkillEntityHelper.getBoolean(map("k", "0"), "k", true));
            assertFalse(SkillEntityHelper.getBoolean(map("k", "no"), "k", true));
            assertFalse(SkillEntityHelper.getBoolean(map("k", "off"), "k", true));
        }

        @Test
        @DisplayName("无法识别/缺失 → 返回默认值")
        void unrecognizedOrDefault() {
            assertTrue(SkillEntityHelper.getBoolean(map("k", "maybe"), "k", true));
            assertFalse(SkillEntityHelper.getBoolean(map("k", "maybe"), "k", false));
            assertTrue(SkillEntityHelper.getBoolean(new HashMap<>(), "k", true));
        }
    }

    @Test
    @DisplayName("SkillContext 重载与 Map 重载行为一致")
    void contextAndMapOverloads_consistent() {
        Map<String, String> m = map("count", "10", "name", "abc");
        SkillContext c = ctx(m);

        assertEquals(SkillEntityHelper.getString(m, "name"), SkillEntityHelper.getString(c, "name"));
        assertEquals(SkillEntityHelper.getInt(m, "count", 0), SkillEntityHelper.getInt(c, "count", 0));
        assertEquals(SkillEntityHelper.getIntClamped(m, "count", 0, 1, 5),
                SkillEntityHelper.getIntClamped(c, "count", 0, 1, 5));
        assertEquals(SkillEntityHelper.getString(m, "missing", "d"),
                SkillEntityHelper.getString(c, "missing", "d"));
    }
}
