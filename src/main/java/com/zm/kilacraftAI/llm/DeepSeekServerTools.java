package com.zm.kilacraftAI.llm;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.zm.kilacraftAI.common.enums.CacheCallTypeEnum;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;

/**
 * DeepSeek 服务端联网工具（{@code deepseek_web_search}）的能力状态。
 *
 * <p>只有部分模型支持服务端工具，{@code /models} 也不声明这项能力，所以对每个「接口地址 + 模型」
 * 探测一次并记住结论。探测请求声明工具但用 {@code tool_choice: none} 整体关闭：服务端的参数校验
 * 发生在 {@code tool_choice} 生效之前，不支持的模型照样返回 400，支持的模型只消耗 1 个 token。</p>
 *
 * <p>结论分三类：2xx 为支持；400 / 422 为不支持；其余状态码与请求异常都算「未能确认」，回到未知、
 * 稍后可以重试——它们不是「不支持」的证据，不能据此永久关闭。</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-16
 */
public final class DeepSeekServerTools {

    /**
     * 请求路径上补探的退避：15 秒起逐次翻倍，封顶 5 分钟。状态未知时由玩家对话顺带触发探测，
     * 启动初期网络未就绪、请求被意外取消这类瞬时故障几秒内就能恢复；
     * 持续异常的端点也不会被每次对话都撞一遍
     */
    private static final long RETRY_BACKOFF_BASE_NANOS = TimeUnit.SECONDS.toNanos(15);
    private static final long RETRY_BACKOFF_MAX_NANOS = TimeUnit.MINUTES.toNanos(5);
    /**
     * 探测从提交到出结论的兜底期限。I/O 线程池队列满时任务会被直接丢弃，
     * 不设期限的话状态会永远停在「探测中」
     */
    private static final long DEFAULT_DEADLINE_SECONDS = 30;
    /**
     * 到期仍无结论时的占位结局
     */
    private static final Outcome TIMED_OUT = new Outcome(State.UNKNOWN, null, new TimeoutException());

    /**
     * 端点对服务端工具的支持情况
     */
    public enum State {
        /**
         * 模型名不含 deepseek，与本功能无关
         */
        NOT_APPLICABLE,
        /**
         * 尚未得出结论：没探测过，或探测没能给出明确答案
         */
        UNKNOWN,
        /**
         * 探测进行中
         */
        PROBING,
        /**
         * 支持
         */
        SUPPORTED,
        /**
         * 不支持
         */
        UNSUPPORTED
    }

    /**
     * 一次探测的执行者：返回 HTTP 状态码，请求本身失败时抛出异常
     */
    @FunctionalInterface
    public interface Prober {
        int probe(String apiUrl, String apiKey, String model) throws Exception;
    }

    /**
     * 探测结局
     *
     * @param state      落定后的状态
     * @param httpStatus 探测响应的状态码；请求本身失败或没有发起探测时为 null
     * @param exception  请求失败的原因；没有则为 null
     */
    public record Outcome(State state, @Nullable Integer httpStatus, @Nullable Exception exception) {
        /**
         * 是否真的发起过探测（否则只是带回已有状态）
         */
        public boolean attempted() {
            return httpStatus != null || exception != null;
        }
    }

    /**
     * 一个「接口地址 + 模型」的状态
     */
    private static final class Entry {
        final AtomicReference<State> state = new AtomicReference<>(State.UNKNOWN);
        /**
         * 在途探测；同一键同时只发一次，后到者等它的结果
         */
        final AtomicReference<CompletableFuture<Outcome>> inFlight = new AtomicReference<>();
        /**
         * 最近一次发起探测的时刻，用于请求路径上的重试间隔；没探测过时为 null
         */
        volatile Long lastAttemptNanos;
        /**
         * 连续没能得出结论的探测次数，决定请求路径上的退避时长
         */
        volatile int inconclusiveProbes;
        /**
         * 真实请求被端点以「工具不可用」拒绝过：探测结论不得再把它翻回「支持」
         */
        volatile boolean rejectedByRequest;
    }

    private final Map<String, Entry> entries = new ConcurrentHashMap<>();
    private final LongSupplier nanoClock;
    private final long deadlineSeconds;

    public DeepSeekServerTools() {
        this(System::nanoTime, DEFAULT_DEADLINE_SECONDS);
    }

    DeepSeekServerTools(LongSupplier nanoClock, long deadlineSeconds) {
        this.nanoClock = nanoClock;
        this.deadlineSeconds = deadlineSeconds;
    }

    /**
     * 模型名是否可能支持服务端工具。{@code -pro} 之类不预先排除，交给探测下结论，避免写死版本
     */
    public static boolean isCandidate(@Nullable String model) {
        return model != null && model.toLowerCase(Locale.ROOT).contains("deepseek");
    }

    /**
     * 某个「接口地址 + 模型」的当前状态
     */
    public State stateOf(String apiUrl, String model) {
        if (!isCandidate(model)) {
            return State.NOT_APPLICABLE;
        }
        Entry entry = entries.get(key(apiUrl, model));
        return entry == null ? State.UNKNOWN : entry.state.get();
    }

    /**
     * 本次请求是否声明工具：只给玩家主动发起的普通对话，由处理器许可，且端点已确认或正在确认支持。
     *
     * <p>探测中也带上：探测在几百毫秒内结束，真不支持的话端点会返回 400，由请求路径上的兜底接住。</p>
     */
    public static boolean shouldAttach(@Nullable CacheCallTypeEnum callType, boolean jsonOutput, boolean handlerAllowsTools, State state) {
        if (callType != CacheCallTypeEnum.NORMAL_CHAT || jsonOutput || !handlerAllowsTools) {
            return false;
        }
        return state == State.SUPPORTED || state == State.PROBING;
    }

    /**
     * 按需发起一次探测
     *
     * @param bypassBackoff 为真时无视重试间隔并从头计退避（重载、诊断这类明确要「再试一次」的场合）
     * @return 探测结局；已有结论或处在重试间隔内时，直接带回当前状态
     */
    public CompletableFuture<Outcome> probeAsync(Executor executor, Prober prober, String apiUrl, String apiKey, String model, boolean bypassBackoff) {
        if (!isCandidate(model)) {
            return CompletableFuture.completedFuture(new Outcome(State.NOT_APPLICABLE, null, null));
        }
        Entry entry = entries.computeIfAbsent(key(apiUrl, model), k -> new Entry());

        CompletableFuture<Outcome> inFlight = entry.inFlight.get();
        if (inFlight != null) {
            return inFlight;
        }
        State current = entry.state.get();
        if (isSettled(current)) {
            return CompletableFuture.completedFuture(new Outcome(current, null, null));
        }
        Long lastAttempt = entry.lastAttemptNanos;
        if (!bypassBackoff && lastAttempt != null && nanoClock.getAsLong() - lastAttempt < backoffNanos(entry.inconclusiveProbes)) {
            return CompletableFuture.completedFuture(new Outcome(current, null, null));
        }

        CompletableFuture<Outcome> future = new CompletableFuture<>();
        if (!entry.inFlight.compareAndSet(null, future)) {
            return entry.inFlight.get();
        }
        future.whenComplete((outcome, error) -> entry.inFlight.compareAndSet(future, null));
        // 抢占期间别的探测可能刚出结论
        current = entry.state.get();
        if (isSettled(current)) {
            future.complete(new Outcome(current, null, null));
            return future;
        }

        entry.lastAttemptNanos = nanoClock.getAsLong();
        if (bypassBackoff) {
            entry.inconclusiveProbes = 0;
        }
        entry.state.set(State.PROBING);
        // 兜底期限走独立的延时器：探测任务被 I/O 线程池丢弃时，状态不能永远停在「探测中」
        CompletableFuture.delayedExecutor(deadlineSeconds, TimeUnit.SECONDS).execute(() -> {
            entry.state.compareAndSet(State.PROBING, State.UNKNOWN);
            future.complete(TIMED_OUT);
        });
        try {
            executor.execute(() -> runProbe(entry, future, prober, apiUrl, apiKey, model));
        } catch (RejectedExecutionException e) {
            entry.state.set(State.UNKNOWN);
            entry.inconclusiveProbes++;
            future.complete(new Outcome(State.UNKNOWN, null, e));
        }
        return future;
    }

    /**
     * 真实请求被端点以「工具不可用」拒绝：记为不支持，后续请求不再声明工具
     */
    public State markUnsupported(String apiUrl, String model) {
        Entry entry = entries.computeIfAbsent(key(apiUrl, model), k -> new Entry());
        entry.rejectedByRequest = true;
        entry.state.set(State.UNSUPPORTED);
        return State.UNSUPPORTED;
    }

    /**
     * 请求体里的 {@code tools} 字段
     */
    public static JsonArray toolsPayload() {
        JsonObject tool = new JsonObject();
        tool.addProperty("type", "deepseek_web_search");
        tool.addProperty("name", "deepseek_web_search");
        JsonArray tools = new JsonArray();
        tools.add(tool);
        return tools;
    }

    /**
     * 探测请求体
     */
    public static JsonObject probeBody(String model) {
        JsonObject message = new JsonObject();
        message.addProperty("role", "user");
        message.addProperty("content", "hi");
        JsonArray messages = new JsonArray();
        messages.add(message);

        JsonObject body = new JsonObject();
        body.addProperty("model", model);
        body.add("messages", messages);
        body.add("tools", toolsPayload());
        body.addProperty("tool_choice", "none");
        body.addProperty("max_tokens", 1);
        body.addProperty("stream", false);
        return body;
    }

    private void runProbe(Entry entry, CompletableFuture<Outcome> future, Prober prober, String apiUrl, String apiKey, String model) {
        Outcome outcome;
        try {
            int status = prober.probe(apiUrl, apiKey, model);
            outcome = new Outcome(classify(status), status, null);
        } catch (Exception e) {
            outcome = new Outcome(State.UNKNOWN, null, e);
        }
        if (outcome.state() == State.SUPPORTED && entry.rejectedByRequest) {
            outcome = new Outcome(State.UNSUPPORTED, outcome.httpStatus(), null);
        }
        if (outcome.state() == State.UNKNOWN) {
            entry.inconclusiveProbes++;
        }
        entry.state.set(outcome.state());
        future.complete(outcome);
    }

    /**
     * 连续 {@code inconclusiveProbes} 次没得出结论后，请求路径上两次探测之间的最小间隔
     */
    static long backoffNanos(int inconclusiveProbes) {
        if (inconclusiveProbes <= 0) {
            return 0;
        }
        int shift = Math.min(inconclusiveProbes - 1, 5);
        return Math.min(RETRY_BACKOFF_BASE_NANOS << shift, RETRY_BACKOFF_MAX_NANOS);
    }

    private static State classify(int status) {
        if (status >= 200 && status < 300) {
            return State.SUPPORTED;
        }
        return status == 400 || status == 422 ? State.UNSUPPORTED : State.UNKNOWN;
    }

    private static boolean isSettled(State state) {
        return state == State.SUPPORTED || state == State.UNSUPPORTED;
    }

    private static String key(String apiUrl, String model) {
        return apiUrl + "\n" + model;
    }
}
