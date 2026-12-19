package com.zm.kilacraftAI.config;

import okhttp3.OkHttpClient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 推理模型客户端是从 LLM 提供商的共享客户端派生的。
 *
 * <p>派生客户端与共享客户端是同一个调度器和连接池，重建时只能换引用，不能清理旧实例——
 * 否则会连带取消玩家正在等待的对话请求。</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-17
 */
class AdminConfigManagerThinkingClientTest {

    @Test
    @DisplayName("派生客户端与共享客户端共用调度器与连接池，只改超时")
    void derivedClientSharesDispatcherAndPool() {
        OkHttpClient shared = new OkHttpClient.Builder().readTimeout(5, TimeUnit.SECONDS).build();

        OkHttpClient derived = AdminConfigManager.deriveThinkingHttpClient(shared, 120);

        assertSame(shared.dispatcher(), derived.dispatcher());
        assertSame(shared.connectionPool(), derived.connectionPool());
        assertEquals(120_000, derived.readTimeoutMillis());
        assertEquals(30_000, derived.connectTimeoutMillis());
        assertEquals(30_000, derived.writeTimeoutMillis());
    }
}
