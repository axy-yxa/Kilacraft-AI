package com.zm.kilacraftAI.skills.framework.lifecycle;

import com.zm.kilacraftAI.skills.framework.lifecycle.event.RequestLifecycleEvents.*;

/**
 * 请求级生命周期钩子（第一层）—— 一次 AI 请求的宏观阶段边界。
 *
 * <p>所有方法 default 空实现，监听器只覆写关心的方法。单个监听器抛异常不影响其他监听器和主链路
 * （由 {@link LifecycleHookRegistry} 的 fire 方法 try-catch 隔离）。</p>
 *
 * <p><b>线程模型</b>：钩子在 CompletableFuture 链上触发，可能在 IO 线程或主线程。
 * 消费者中访问 Bukkit API 须自行经 {@code FoliaCompat.runTask} 切线程。</p>
 *
 * <p><b>典型消费者</b>：</p>
 * <ul>
 *   <li>{@code ModChannelHandler}（内置）：事件 → 协议包统一转发</li>
 *   <li>第三方审计/集成插件：请求计数、耗时统计、Discord webhook、Prometheus metrics</li>
 *   <li>自定义限流：{@link #onRequestBegin} 拦截</li>
 * </ul>
 *
 * @author Zm_Mmm
 * @since 2026-08-11
 */
public interface RequestLifecycleHook {

    /**
     * 请求开始（tryBegin 成功，进入处理流程前）。
     */
    default void onRequestBegin(RequestEvent event) {
    }

    /**
     * 意图识别开始（recognizeIntent 调用前）。
     */
    default void onRecognitionStart(RecognitionEvent event) {
    }

    /**
     * 意图识别完成（TaskPlan 就绪，dispatchIntentResult 入口）。
     */
    default void onRecognitionComplete(RecognitionEvent event) {
    }

    /**
     * 技能执行开始（handleTaskPlan 入口）。
     */
    default void onExecutionStart(ExecutionEvent event) {
    }

    /**
     * 裁决开始（ReAct 闭环，VerdictService LLM 调用前）。
     */
    default void onVerdictStart(VerdictEvent event) {
    }

    /**
     * 裁决完成（VerdictService 返回 ExecutionVerdict 后）。
     */
    default void onVerdictComplete(VerdictEvent event) {
    }

    /**
     * REPLAN 重规划（BatchReActLoop 重新走意图识别前）。
     */
    default void onReplan(ReplanEvent event) {
    }

    /**
     * 最终回复生成开始（二次分析 / 普通对话 LLM 调用前）。
     */
    default void onResponseStart(ResponseEvent event) {
    }

    /**
     * 最终回复完成（saveToHistory 前，含完整回复与 reasoning）。
     */
    default void onResponseComplete(ResponseEvent event) {
    }

    /**
     * 请求结束（终态，含耗时）。
     */
    default void onRequestEnd(RequestEvent event) {
    }

    /**
     * 请求取消（横切，任意阶段均可触发）。cause 区分 STOP/QUIT/PLUGIN_DISABLE。
     */
    default void onCancel(CancelEvent event) {
    }
}
