package com.zm.kilacraftAI.service.lifecycle;

import com.zm.kilacraftAI.skills.framework.lifecycle.publish.KilacraftLifecycleEvent;
import com.zm.kilacraftAI.skills.framework.lifecycle.publish.KilacraftRequestBeginEvent;
import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 生命周期事件分发器测试：FIFO 保序、队列满丢弃、关闭后拒收。
 *
 * @author Zm_Mmm
 * @since 2026-08-16
 */
class LifecycleEventDispatcherTest {

    private static final UUID PID = UUID.randomUUID();

    @Test
    void eventsDispatchedInFifoOrder() throws InterruptedException {
        CopyOnWriteArrayList<KilacraftLifecycleEvent> received = new CopyOnWriteArrayList<>();
        CountDownLatch latch = new CountDownLatch(3);
        LifecycleEventDispatcher dispatcher = new LifecycleEventDispatcher(event -> {
            received.add(event);
            latch.countDown();
        });

        dispatcher.enqueue(new KilacraftRequestBeginEvent(PID, 0L, "msg1", "COMMAND", 1L, 0));
        dispatcher.enqueue(new KilacraftRequestBeginEvent(PID, 0L, "msg2", "COMMAND", 2L, 0));
        dispatcher.enqueue(new KilacraftRequestBeginEvent(PID, 0L, "msg3", "COMMAND", 3L, 0));

        assertTrue(latch.await(5, TimeUnit.SECONDS), "3 个事件应在 5 秒内分发完成");
        assertEquals(3, received.size());
        assertEquals("msg1", ((KilacraftRequestBeginEvent) received.get(0)).getMessage());
        assertEquals("msg2", ((KilacraftRequestBeginEvent) received.get(1)).getMessage());
        assertEquals("msg3", ((KilacraftRequestBeginEvent) received.get(2)).getMessage());
        dispatcher.shutdown();
    }

    @Test
    void queueOverflowDropsEvents() throws InterruptedException {
        AtomicInteger delivered = new AtomicInteger(0);
        CountDownLatch release = new CountDownLatch(1);
        LifecycleEventDispatcher dispatcher = new LifecycleEventDispatcher(event -> {
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            delivered.incrementAndGet();
        }, 1);

        // 第 1 个事件被 worker 取走并阻塞；第 2 个占满队列；第 3 个队列满被丢弃
        dispatcher.enqueue(new KilacraftRequestBeginEvent(PID, 0L, "a", "COMMAND", 1L, 0));
        dispatcher.enqueue(new KilacraftRequestBeginEvent(PID, 0L, "b", "COMMAND", 2L, 0));
        dispatcher.enqueue(new KilacraftRequestBeginEvent(PID, 0L, "c", "COMMAND", 3L, 0));
        release.countDown();

        Thread.sleep(500);
        assertEquals(2, delivered.get(), "容量 1 的队列满后第 3 个事件应被丢弃");
        dispatcher.shutdown();
    }

    @Test
    void enqueueAfterShutdownIsIgnored() throws InterruptedException {
        AtomicInteger delivered = new AtomicInteger(0);
        LifecycleEventDispatcher dispatcher = new LifecycleEventDispatcher(event -> delivered.incrementAndGet());

        dispatcher.enqueue(new KilacraftRequestBeginEvent(PID, 0L, "a", "COMMAND", 1L, 0));
        dispatcher.shutdown();
        Thread.sleep(200);

        dispatcher.enqueue(new KilacraftRequestBeginEvent(PID, 0L, "b", "COMMAND", 2L, 0));
        Thread.sleep(200);

        assertEquals(1, delivered.get(), "关闭后入队的事件不应被分发");
    }

    @Test
    void nullEventIgnored() {
        AtomicInteger delivered = new AtomicInteger(0);
        LifecycleEventDispatcher dispatcher = new LifecycleEventDispatcher(event -> delivered.incrementAndGet());
        assertDoesNotThrow(() -> dispatcher.enqueue(null));
        dispatcher.shutdown();
        assertEquals(0, delivered.get());
    }

    @Test
    void initReturnsSingletonInstance() {
        LifecycleEventDispatcher first = LifecycleEventDispatcher.init(event -> {
        });
        LifecycleEventDispatcher second = LifecycleEventDispatcher.init(event -> {
        });
        assertSame(first, second, "init 应返回同一全局实例");
        first.shutdown();
    }
}
