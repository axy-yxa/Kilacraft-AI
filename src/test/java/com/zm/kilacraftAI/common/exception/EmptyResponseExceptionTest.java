package com.zm.kilacraftAI.common.exception;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * EmptyResponseException 单元测试。
 *
 * <p>该异常用于让 LLM 空响应沿 {@code CompletableFuture} 异常通道传播，
 * 关键约束：必须是 unchecked（{@code supplyAsync} 的 {@code Supplier} 不能抛 checked）。</p>
 *
 * @author Zm_Mmm
 * @since 2026-06-16
 */
class EmptyResponseExceptionTest {

    @Test
    @DisplayName("必须是 RuntimeException（unchecked）")
    void mustBeUnchecked() {
        assertTrue(RuntimeException.class.isAssignableFrom(EmptyResponseException.class),
            "EmptyResponseException 必须继承 RuntimeException，否则 supplyAsync 的 Supplier 无法抛出");
    }

    @Test
    @DisplayName("携带消息，无 cause")
    void messageWithoutCause() {
        EmptyResponseException e = new EmptyResponseException("AI 暂时无法回复，请稍后再试");
        assertEquals("AI 暂时无法回复，请稍后再试", e.getMessage());
        assertNull(e.getCause());
    }

    @Test
    @DisplayName("可在 Supplier（supplyAsync 上下文）中抛出")
    void canBeThrownInSupplier() {
        Supplier<String> supplier = () -> {
            throw new EmptyResponseException("empty");
        };
        EmptyResponseException thrown = assertThrows(EmptyResponseException.class, supplier::get);
        assertEquals("empty", thrown.getMessage());
    }

    @Test
    @DisplayName("initCause 设置异常链（上层可追溯根因）")
    void withCause() {
        IOException root = new IOException("connection reset");
        EmptyResponseException e = new EmptyResponseException("AI 无法回复");
        e.initCause(root);
        assertEquals(root, e.getCause());
    }

    @Test
    @DisplayName("try-catch 多态：被 catch(Exception) 正确捕获（unchecked 兼容）")
    void caughtByExceptionCatch() {
        try {
            throw new EmptyResponseException("test");
        } catch (Exception e) {
            assertTrue(e instanceof EmptyResponseException);
        }
    }
}
