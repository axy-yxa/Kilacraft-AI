package com.zm.kilacraftAI.service.lifecycle;

import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.i18n.I18nService;
import com.zm.kilacraftAI.skills.framework.lifecycle.publish.KilacraftLifecycleEvent;

import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * 生命周期事件分发器——异步单线程 + 有界队列，把公开事件交给分发函数（生产为 Bukkit callEvent）。
 *
 * <p>设计动机：第三方订阅者的代码绝不进入 AI 请求链路——事件经本分发器异步投递，第三方
 * handler 在专属线程执行；队列满时直接丢弃并告警（绝不阻塞），分发函数与 AI 链路完全解耦。
 * 单线程保证事件全局 FIFO 顺序。关闭样板与 IO 池一致（shutdown → 等待 → 强制）。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-16
 */
public final class LifecycleEventDispatcher {

    /**
     * 默认队列容量：单请求约 15-25 个事件，2048 可容纳约百个请求的突发。
     */
    private static final int DEFAULT_QUEUE_CAPACITY = 2048;

    private static volatile LifecycleEventDispatcher instance;

    private final ThreadPoolExecutor executor;
    private final Consumer<KilacraftLifecycleEvent> dispatchFn;

    /**
     * @param dispatchFn 分发函数（生产传 {@code pluginManager::callEvent}）
     */
    public LifecycleEventDispatcher(Consumer<KilacraftLifecycleEvent> dispatchFn) {
        this(dispatchFn, DEFAULT_QUEUE_CAPACITY);
    }

    /**
     * @param capacity 队列容量（小容量用于验证丢弃路径）
     */
    LifecycleEventDispatcher(Consumer<KilacraftLifecycleEvent> dispatchFn, int capacity) {
        this.dispatchFn = dispatchFn;
        this.executor = new ThreadPoolExecutor(1, 1, 60L, TimeUnit.SECONDS, new LinkedBlockingQueue<>(capacity), r -> {
            Thread t = new Thread(r, "KilacraftAI-LifecycleEvent");
            t.setDaemon(true);
            return t;
        }, (r, ex) -> PluginLoggerUtil.warn("生命周期钩子", I18nService.tr("生命周期事件队列已满，丢弃事件（活跃: {}，队列: {}）", ex.getActiveCount(), ex.getQueue().size())));
    }

    /**
     * 初始化全局单例（生产装配一次；重复调用返回既有实例）。
     */
    public static synchronized LifecycleEventDispatcher init(Consumer<KilacraftLifecycleEvent> dispatchFn) {
        if (instance == null) {
            instance = new LifecycleEventDispatcher(dispatchFn);
        }
        return instance;
    }

    /**
     * 全局单例（未初始化时为 null，供 onDisable 关闭用）。
     */
    public static LifecycleEventDispatcher getInstance() {
        return instance;
    }

    /**
     * 入队一个事件。分发器已关闭或队列满（拒绝策略已告警）时静默丢弃。
     */
    public void enqueue(KilacraftLifecycleEvent event) {
        if (event == null || executor.isShutdown()) {
            return;
        }
        try {
            executor.execute(() -> dispatchFn.accept(event));
        } catch (RejectedExecutionException ignored) {
            // 拒绝策略已记录告警；正常关闭竞态下静默
        }
    }

    /**
     * 关闭分发器：等待在队事件分发完成（最多 5 秒），超时强制清空。
     */
    public void shutdown() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                PluginLoggerUtil.warn("生命周期钩子", I18nService.tr("生命周期事件分发器强制关闭，残留事件: {}", executor.getQueue().size()));
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
