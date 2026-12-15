package com.zm.kilacraftAI.common.util;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ArithmeticUtil 单元测试
 *
 * <p>覆盖：单次二元算术求值、占位符替换后的派生阈值/金额场景、以及各类不应求值的情况。</p>
 *
 * @author Zm_Mmm
 * @since 2026-06-15
 */
class ArithmeticUtilTest {

    // ========== tryEvalBinary ==========

    @Nested
    @DisplayName("tryEvalBinary - 单次二元运算")
    class TryEvalBinary {

        @Test
        @DisplayName("四则运算基本场景")
        void fourOps() {
            assertEquals(15.0, ArithmeticUtil.tryEvalBinary("20-5"));
            assertEquals(874.0, ArithmeticUtil.tryEvalBinary("2622/3"), 0.001);
            assertEquals(90.0, ArithmeticUtil.tryEvalBinary("100*0.9"));
            assertEquals(150.0, ArithmeticUtil.tryEvalBinary("100+50"));
        }

        @Test
        @DisplayName("小数与负数")
        void decimalAndNegative() {
            assertEquals(15.0, ArithmeticUtil.tryEvalBinary("20.0-5"));
            assertEquals(874.4166, ArithmeticUtil.tryEvalBinary("2623.25/3"), 0.001);
            assertEquals(-30.0, ArithmeticUtil.tryEvalBinary("-10*3"));
            assertEquals(70.0, ArithmeticUtil.tryEvalBinary("100+-30"));
        }

        @Test
        @DisplayName("前后空白容忍")
        void whitespace() {
            assertEquals(15.0, ArithmeticUtil.tryEvalBinary("  20 - 5  "));
        }

        @Test
        @DisplayName("占位符替换后的派生阈值（核心场景：血量比现在少5）")
        void derivedThreshold() {
            // 外层 TaskExecutor 已把 {step_0.health} 替换为 20
            assertEquals(15.0, ArithmeticUtil.tryEvalBinary("20-5"));
            // {step_0.balance} 替换为 2623.25 后的三分之一
            assertEquals(874.4166, ArithmeticUtil.tryEvalBinary("2623.25/3"), 0.001);
        }

        @Test
        @DisplayName("除零返回 null（不抛异常）")
        void divideByZero() {
            assertNull(ArithmeticUtil.tryEvalBinary("100/0"));
        }

        @Test
        @DisplayName("非算术字符串返回 null")
        void nonArithmetic() {
            assertNull(ArithmeticUtil.tryEvalBinary("GRASS_BLOCK"));
            assertNull(ArithmeticUtil.tryEvalBinary("DIAMOND"));
            assertNull(ArithmeticUtil.tryEvalBinary("余额"));
        }

        @Test
        @DisplayName("纯数字（无运算符）返回 null —— 由调用方按纯数字处理")
        void pureNumber() {
            assertNull(ArithmeticUtil.tryEvalBinary("15"));
            assertNull(ArithmeticUtil.tryEvalBinary("5.5"));
        }

        @Test
        @DisplayName("复合运算/括号/百分号不支持 → 返回 null")
        void compoundNotSupported() {
            assertNull(ArithmeticUtil.tryEvalBinary("2623.25/2+100"));
            assertNull(ArithmeticUtil.tryEvalBinary("100*(2+3)"));
            assertNull(ArithmeticUtil.tryEvalBinary("100*30%"));
        }

        @Test
        @DisplayName("未解析的占位符不算术求值 → 返回 null")
        void unresolvedPlaceholder() {
            assertNull(ArithmeticUtil.tryEvalBinary("{step_0.health}-5"));
            assertNull(ArithmeticUtil.tryEvalBinary("{step_0.balance}/3"));
        }

        @Test
        @DisplayName("文本混算术不求值 → 返回 null")
        void textMixed() {
            assertNull(ArithmeticUtil.tryEvalBinary("余额是2623.25/2"));
        }

        @Test
        @DisplayName("科学计数法不支持 → 返回 null")
        void scientificNotationNotSupported() {
            assertNull(ArithmeticUtil.tryEvalBinary("1e5+5"));
        }

        @Test
        @DisplayName("超大数字溢出 → 返回 Double（不抛异常）")
        void largeNumbers() {
            Double r = ArithmeticUtil.tryEvalBinary("999999999999999+1");
            assertNotNull(r);
        }

        @Test
        @DisplayName("连锁运算不支持 → 返回 null")
        void chainOperationNotSupported() {
            assertNull(ArithmeticUtil.tryEvalBinary("3+5-2"));
            assertNull(ArithmeticUtil.tryEvalBinary("10*2/5"));
        }

        @Test
        @DisplayName("前导零数字 → 正常解析")
        void leadingZeros() {
            assertEquals(15.0, ArithmeticUtil.tryEvalBinary("005+010"));
        }
    }

    // ========== evalAndFormat ==========

    @Nested
    @DisplayName("evalAndFormat - 求值并格式化")
    class EvalAndFormat {

        @Test
        @DisplayName("求值并去尾零")
        void formatTrailingZeros() {
            assertEquals("15", ArithmeticUtil.evalAndFormat("20-5"));
            assertEquals("90", ArithmeticUtil.evalAndFormat("100*0.9"));
            assertEquals("874.42", ArithmeticUtil.evalAndFormat("2623.25/3"));
        }

        @Test
        @DisplayName("非算术原样返回")
        void passthrough() {
            assertEquals("GRASS_BLOCK", ArithmeticUtil.evalAndFormat("GRASS_BLOCK"));
            assertEquals("15", ArithmeticUtil.evalAndFormat("15"));
            assertEquals("{step_0.health}-5", ArithmeticUtil.evalAndFormat("{step_0.health}-5"));
            assertEquals("余额2623.25", ArithmeticUtil.evalAndFormat("余额2623.25"));
        }

        @Test
        @DisplayName("null / 空串安全")
        void nullAndEmpty() {
            assertNull(ArithmeticUtil.evalAndFormat(null));
            assertEquals("", ArithmeticUtil.evalAndFormat(""));
        }

        @Test
        @DisplayName("±0（含 -0.0）统一为 \"0\"，避免去尾零残留 \"-\"")
        void zeroAndNegativeZero() {
            assertEquals("0", ArithmeticUtil.evalAndFormat("0*5"));
            assertEquals("0", ArithmeticUtil.evalAndFormat("0-0"));
            // -1*0 = -0.0：修复前格式化为 "-0.00" → 去尾零残留 "-"；修复后统一为 "0"
            assertEquals("0", ArithmeticUtil.evalAndFormat("-1*0"));
            assertEquals("0", ArithmeticUtil.evalAndFormat("5*-0"));
        }
    }
}
