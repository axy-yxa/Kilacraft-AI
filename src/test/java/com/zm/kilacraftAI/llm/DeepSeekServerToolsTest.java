package com.zm.kilacraftAI.llm;

import com.google.gson.JsonObject;
import com.zm.kilacraftAI.common.enums.CacheCallTypeEnum;
import com.zm.kilacraftAI.llm.DeepSeekServerTools.Outcome;
import com.zm.kilacraftAI.llm.DeepSeekServerTools.Prober;
import com.zm.kilacraftAI.llm.DeepSeekServerTools.State;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * DeepSeek 服务端联网工具的能力状态机：探测结论的映射、按键记忆、单飞、重试间隔与兜底期限。
 *
 * @author Zm_Mmm
 * @since 2026-12-16
 */
class DeepSeekServerToolsTest {

    private static final String URL = "https://api.deepseek.com/v1/chat/completions";
    private static final String MODEL = "deepseek-flash";
    private static final Executor DIRECT = Runnable::run;

    private long now = 1L;
    private final DeepSeekServerTools tools = new DeepSeekServerTools(() -> now, 30);

    @Test
    @DisplayName("2xx 落为支持，400 / 422 落为不支持")
    void statusCodesMapToVerdicts() throws Exception {
        for (int status : new int[]{200, 204}) {
            Outcome outcome = probe(urlKey(status), status);
            assertEquals(State.SUPPORTED, outcome.state());
            assertEquals(status, outcome.httpStatus());
            assertTrue(outcome.attempted());
        }
        for (int status : new int[]{400, 422}) {
            assertEquals(State.UNSUPPORTED, probe(urlKey(status), status).state());
        }
    }

    @Test
    @DisplayName("鉴权、限流、服务端错误都只是「未能确认」，不永久拉黑")
    void inconclusiveStatusesStayUnknown() throws Exception {
        for (int status : new int[]{401, 403, 404, 429, 500, 503}) {
            Outcome outcome = probe(urlKey(status), status);
            assertEquals(State.UNKNOWN, outcome.state(), "HTTP " + status);
            assertEquals(status, outcome.httpStatus());
        }
    }

    @Test
    @DisplayName("探测请求抛出异常时回到未知：IO 异常与地址非法的非受检异常都算")
    void exceptionsStayUnknown() throws Exception {
        Outcome io = tools.probeAsync(DIRECT, (u, k, m) -> {
            throw new IOException("connect refused");
        }, URL, "k", MODEL, false).get();
        assertEquals(State.UNKNOWN, io.state());
        assertTrue(io.exception() instanceof IOException);

        Outcome unchecked = tools.probeAsync(DIRECT, (u, k, m) -> {
            throw new IllegalArgumentException("unexpected url");
        }, URL + "/x", "k", MODEL, false).get();
        assertEquals(State.UNKNOWN, unchecked.state());
        assertTrue(unchecked.exception() instanceof IllegalArgumentException);
    }

    @Test
    @DisplayName("同一键并发只发一次探测，后到者拿到同一个结果")
    void concurrentProbesShareOneRequest() throws Exception {
        Deque<Runnable> queued = new ArrayDeque<>();
        AtomicInteger calls = new AtomicInteger();
        Prober prober = (u, k, m) -> {
            calls.incrementAndGet();
            return 200;
        };

        CompletableFuture<Outcome> first = tools.probeAsync(queued::add, prober, URL, "k", MODEL, false);
        CompletableFuture<Outcome> second = tools.probeAsync(queued::add, prober, URL, "k", MODEL, true);
        assertSame(first, second);
        assertEquals(1, queued.size());
        assertEquals(State.PROBING, tools.stateOf(URL, MODEL));

        queued.poll().run();
        assertEquals(State.SUPPORTED, first.get().state());
        assertEquals(1, calls.get());
    }

    @Test
    @DisplayName("结论按「接口地址 + 模型」记忆：已有结论的键不再探测，别的键不受影响")
    void verdictsAreRememberedPerKey() throws Exception {
        probe(URL, 200);
        probe(URL + "/relay", 400);

        AtomicInteger calls = new AtomicInteger();
        Prober prober = (u, k, m) -> {
            calls.incrementAndGet();
            return 500;
        };
        assertFalse(tools.probeAsync(DIRECT, prober, URL, "k", MODEL, true).get().attempted());
        assertFalse(tools.probeAsync(DIRECT, prober, URL + "/relay", "k", MODEL, true).get().attempted());
        assertEquals(0, calls.get());
        assertEquals(State.SUPPORTED, tools.stateOf(URL, MODEL));
        assertEquals(State.UNSUPPORTED, tools.stateOf(URL + "/relay", MODEL));
        assertEquals(State.UNKNOWN, tools.stateOf(URL, "deepseek-v4-pro"));
        assertEquals(State.UNKNOWN, tools.stateOf(URL + "/other", MODEL));
    }

    @Test
    @DisplayName("状态未知时请求路径上的补探按 15 秒、30 秒、60 秒…递增退避；明确要求重试的调用无视退避并从头计")
    void requestPathProbingIsThrottled() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        Prober failing = (u, k, m) -> {
            calls.incrementAndGet();
            throw new IOException("down");
        };
        assertEquals(State.UNKNOWN, tools.probeAsync(DIRECT, failing, URL, "k", MODEL, false).get().state());
        assertEquals(1, calls.get());

        // 第一次失败后等 15 秒
        assertFalse(tools.probeAsync(DIRECT, failing, URL, "k", MODEL, false).get().attempted());
        now += TimeUnit.SECONDS.toNanos(15);
        assertTrue(tools.probeAsync(DIRECT, failing, URL, "k", MODEL, false).get().attempted());
        assertEquals(2, calls.get());

        // 第二次失败后等 30 秒
        now += TimeUnit.SECONDS.toNanos(29);
        assertFalse(tools.probeAsync(DIRECT, failing, URL, "k", MODEL, false).get().attempted());
        now += TimeUnit.SECONDS.toNanos(1);
        assertTrue(tools.probeAsync(DIRECT, failing, URL, "k", MODEL, false).get().attempted());
        assertEquals(3, calls.get());

        // 第三次失败后本该等 60 秒，明确重试不受此限，且下一轮退避重新从 15 秒起
        assertTrue(tools.probeAsync(DIRECT, failing, URL, "k", MODEL, true).get().attempted());
        assertEquals(4, calls.get());
        now += TimeUnit.SECONDS.toNanos(15);
        assertTrue(tools.probeAsync(DIRECT, failing, URL, "k", MODEL, false).get().attempted());
        assertEquals(5, calls.get());
    }

    @Test
    @DisplayName("退避逐次翻倍但封顶 5 分钟")
    void backoffIsCappedAtFiveMinutes() {
        assertEquals(0, DeepSeekServerTools.backoffNanos(0));
        assertEquals(TimeUnit.SECONDS.toNanos(15), DeepSeekServerTools.backoffNanos(1));
        assertEquals(TimeUnit.SECONDS.toNanos(30), DeepSeekServerTools.backoffNanos(2));
        assertEquals(TimeUnit.SECONDS.toNanos(240), DeepSeekServerTools.backoffNanos(5));
        assertEquals(TimeUnit.MINUTES.toNanos(5), DeepSeekServerTools.backoffNanos(6));
        assertEquals(TimeUnit.MINUTES.toNanos(5), DeepSeekServerTools.backoffNanos(50));
    }

    @Test
    @DisplayName("真实请求被端点拒绝后，迟到的探测结论不能把状态翻回支持")
    void rejectionByRealRequestWins() throws Exception {
        Deque<Runnable> queued = new ArrayDeque<>();
        CompletableFuture<Outcome> late = tools.probeAsync(queued::add, (u, k, m) -> 200, URL, "k", MODEL, false);

        assertEquals(State.UNSUPPORTED, tools.markUnsupported(URL, MODEL));
        queued.poll().run();
        assertEquals(State.UNSUPPORTED, late.get().state());
        assertEquals(State.UNSUPPORTED, tools.stateOf(URL, MODEL));
    }

    @Test
    @DisplayName("探测任务迟迟不执行时，到期回到未知；迟到的结果仍然生效")
    void hungProbeReturnsToUnknownThenAppliesLateResult() throws Exception {
        // 期限取 1 秒而不是 0：期限走的是系统延时器而不是注入的时钟，取 0 会与下面的断言抢跑
        DeepSeekServerTools quickDeadline = new DeepSeekServerTools(() -> now, 1);
        Deque<Runnable> queued = new ArrayDeque<>();

        CompletableFuture<Outcome> future = quickDeadline.probeAsync(queued::add, (u, k, m) -> 200, URL, "k", MODEL, false);
        assertEquals(State.PROBING, quickDeadline.stateOf(URL, MODEL));
        assertTrue(future.get(5, TimeUnit.SECONDS).exception() instanceof java.util.concurrent.TimeoutException);
        assertEquals(State.UNKNOWN, quickDeadline.stateOf(URL, MODEL));

        queued.poll().run();
        assertEquals(State.SUPPORTED, quickDeadline.stateOf(URL, MODEL));
    }

    @Test
    @DisplayName("执行器拒绝任务时立刻回到未知；被拒绝也算一次尝试，同样受退避约束")
    void rejectedSubmissionStaysUnknown() throws Exception {
        Executor rejecting = task -> {
            throw new RejectedExecutionException("pool is saturated");
        };
        Outcome outcome = tools.probeAsync(rejecting, (u, k, m) -> 200, URL, "k", MODEL, false).get();
        assertEquals(State.UNKNOWN, outcome.state());
        assertTrue(outcome.exception() instanceof RejectedExecutionException);
        assertEquals(State.UNKNOWN, tools.stateOf(URL, MODEL));

        // 线程池正忙，紧接着的对话不该每次都去撞一遍
        assertFalse(tools.probeAsync(rejecting, (u, k, m) -> 200, URL, "k", MODEL, false).get().attempted());
        now += TimeUnit.SECONDS.toNanos(15);
        assertEquals(State.SUPPORTED, probe(URL, 200).state());
    }

    @Test
    @DisplayName("模型名不含 deepseek 时与本功能无关，也不发探测")
    void nonDeepSeekModelsAreNotApplicable() throws Exception {
        assertEquals(State.NOT_APPLICABLE, tools.stateOf(URL, "gpt-4o"));
        assertEquals(State.NOT_APPLICABLE, tools.stateOf(URL, null));
        Outcome outcome = tools.probeAsync(DIRECT, (u, k, m) -> {
            fail("不应发起探测");
            return 200;
        }, URL, "k", "glm-4.7", false).get();
        assertEquals(State.NOT_APPLICABLE, outcome.state());
        assertFalse(outcome.attempted());
        assertTrue(DeepSeekServerTools.isCandidate("DeepSeek-Flash"));
        assertTrue(DeepSeekServerTools.isCandidate("deepseek-v4-pro"));
    }

    @Test
    @DisplayName("shouldAttach：普通对话、非 JSON、处理器许可、端点支持或探测中，四者缺一不可")
    void shouldAttachRequiresEveryCondition() {
        for (State state : State.values()) {
            boolean expected = state == State.SUPPORTED || state == State.PROBING;
            assertEquals(expected, DeepSeekServerTools.shouldAttach(CacheCallTypeEnum.NORMAL_CHAT, false, true, state), state.name());
        }
        assertFalse(DeepSeekServerTools.shouldAttach(CacheCallTypeEnum.SECONDARY_ANALYSIS, false, true, State.SUPPORTED));
        assertFalse(DeepSeekServerTools.shouldAttach(CacheCallTypeEnum.SUGGESTION, false, true, State.SUPPORTED));
        assertFalse(DeepSeekServerTools.shouldAttach(null, false, true, State.SUPPORTED));
        assertFalse(DeepSeekServerTools.shouldAttach(CacheCallTypeEnum.NORMAL_CHAT, true, true, State.SUPPORTED));
        assertFalse(DeepSeekServerTools.shouldAttach(CacheCallTypeEnum.NORMAL_CHAT, false, false, State.SUPPORTED));
    }

    @Test
    @DisplayName("工具载荷与探测请求体的形状")
    void payloadShapes() {
        assertEquals("[{\"type\":\"deepseek_web_search\",\"name\":\"deepseek_web_search\"}]", DeepSeekServerTools.toolsPayload().toString());

        JsonObject body = DeepSeekServerTools.probeBody(MODEL);
        assertEquals(MODEL, body.get("model").getAsString());
        assertEquals("none", body.get("tool_choice").getAsString());
        assertEquals(1, body.get("max_tokens").getAsInt());
        assertFalse(body.get("stream").getAsBoolean());
        assertEquals("hi", body.getAsJsonArray("messages").get(0).getAsJsonObject().get("content").getAsString());
        assertEquals("deepseek_web_search", body.getAsJsonArray("tools").get(0).getAsJsonObject().get("type").getAsString());
    }

    private Outcome probe(String apiUrl, int status) throws Exception {
        return tools.probeAsync(DIRECT, (u, k, m) -> status, apiUrl, "k", MODEL, false).get();
    }

    private static String urlKey(int status) {
        return URL + "/probe-" + status;
    }
}
