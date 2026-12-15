package com.zm.kilacraftAI.service.playerwatch;

import com.zm.kilacraftAI.KilacraftAI;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link PlayerWatchService} 单测：订阅 CRUD、去重、事件归一化、订阅者下线清空。
 *
 * <p>纯逻辑层，不依赖 Bukkit 运行时（Listener 事件分发走 Bukkit.getOnlinePlayers，
 * 单测只覆盖 CRUD 与 normalizeTrigger 这类无副作用的逻辑）。</p>
 *
 * @author Zm_Mmm
 * @since 2026-07-21
 */
@DisplayName("PlayerWatchService 订阅管理")
class PlayerWatchServiceTest {

    private PlayerWatchService service;
    private UUID subscriber;

    @BeforeEach
    void setUp() {
        KilacraftAI plugin = mock(KilacraftAI.class);
        when(plugin.getLlmOutputCoordinator()).thenReturn(null);
        service = new PlayerWatchService(plugin);
        subscriber = UUID.randomUUID();
    }

    @Test
    @DisplayName("subscribe 首次订阅成功，trigger_event 缺省归一化为 BOTH")
    void subscribeDefaultsToBoth() {
        PlayerWatchService.SubscribeResult r = service.subscribe(subscriber, "Steve", null, null);
        assertEquals(1, r.count());
        assertNotNull(r.message());

        List<PlayerWatchService.Subscription> subs = service.query(subscriber);
        assertEquals(1, subs.size());
        assertEquals("Steve", subs.get(0).targetName());
        assertEquals("BOTH", subs.get(0).triggerEvent());
    }

    @Test
    @DisplayName("subscribe 同 target+trigger 视为刷新（去重），不新增")
    void subscribeSameTargetRefreshes() {
        service.subscribe(subscriber, "Steve", "JOIN", "first");
        PlayerWatchService.SubscribeResult r = service.subscribe(subscriber, "Steve", "JOIN", "second");

        assertEquals(1, r.count());
        List<PlayerWatchService.Subscription> subs = service.query(subscriber);
        assertEquals(1, subs.size());
        assertEquals("second", subs.get(0).note());
    }

    @Test
    @DisplayName("subscribe JOIN 与 QUIT 视为不同订阅（共存）")
    void subscribeDifferentTriggersCoexist() {
        service.subscribe(subscriber, "Steve", "JOIN", null);
        service.subscribe(subscriber, "Steve", "QUIT", null);

        assertEquals(2, service.query(subscriber).size());
    }

    @Test
    @DisplayName("subscribe trigger_event 各种表达归一化（JOIN/ONLINE/大小写）")
    void subscribeTriggerNormalization() {
        service.subscribe(subscriber, "Steve", "join", null);
        service.subscribe(subscriber, "Alex", "online", null);
        service.subscribe(subscriber, "Bob", "ONLINE", null);

        List<PlayerWatchService.Subscription> subs = service.query(subscriber);
        assertEquals("JOIN", subs.get(0).triggerEvent());
        assertEquals("JOIN", subs.get(1).triggerEvent());
        assertEquals("JOIN", subs.get(2).triggerEvent());
    }

    @Test
    @DisplayName("subscribe 非法 trigger_event 降级为 BOTH")
    void subscribeInvalidTriggerDegradesToBoth() {
        service.subscribe(subscriber, "Steve", "INVALID", null);
        assertEquals("BOTH", service.query(subscriber).get(0).triggerEvent());
    }

    @Test
    @DisplayName("subscribe 目标玩家名大小写不敏感去重")
    void subscribeTargetNameCaseInsensitive() {
        service.subscribe(subscriber, "Steve", "JOIN", null);
        service.subscribe(subscriber, "STEVE", "JOIN", null);

        assertEquals(1, service.query(subscriber).size());
    }

    @Test
    @DisplayName("unsubscribe 按 target+trigger 取消")
    void unsubscribeByTargetAndTrigger() {
        service.subscribe(subscriber, "Steve", "JOIN", null);
        service.subscribe(subscriber, "Steve", "QUIT", null);

        int removed = service.unsubscribe(subscriber, "Steve", "JOIN");
        assertEquals(1, removed);
        assertEquals(1, service.query(subscriber).size());
        assertEquals("QUIT", service.query(subscriber).get(0).triggerEvent());
    }

    @Test
    @DisplayName("unsubscribe 仅给 target，取消该玩家的所有订阅")
    void unsubscribeByTargetAll() {
        service.subscribe(subscriber, "Steve", "JOIN", null);
        service.subscribe(subscriber, "Steve", "QUIT", null);
        service.subscribe(subscriber, "Alex", "JOIN", null);

        int removed = service.unsubscribe(subscriber, "Steve", null);
        assertEquals(2, removed);
        assertEquals(1, service.query(subscriber).size());
    }

    @Test
    @DisplayName("unsubscribeAll 清空订阅者全部订阅")
    void unsubscribeAll() {
        service.subscribe(subscriber, "Steve", null, null);
        service.subscribe(subscriber, "Alex", null, null);

        int removed = service.unsubscribeAll(subscriber);
        assertEquals(2, removed);
        assertTrue(service.query(subscriber).isEmpty());
    }

    @Test
    @DisplayName("unsubscribe 不存在的订阅返回 0")
    void unsubscribeNonexistent() {
        assertEquals(0, service.unsubscribe(subscriber, "Ghost", null));
        assertEquals(0, service.unsubscribeAll(subscriber));
    }
}
