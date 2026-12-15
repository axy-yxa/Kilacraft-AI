package com.zm.kilacraftAI.service.announcement;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.config.ConfigManager;
import com.zm.kilacraftAI.i18n.I18nService;
import org.bukkit.plugin.PluginDescriptionFile;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 官方公告服务测试：解析防御 / 主备源回退 / last-good / TTL 门 / single-flight / 问候取件
 *
 * @author Zm_Mmm
 * @since 2026-08-16
 */
class AnnouncementServiceTest {

    private static final String BODY = """
            [
              {"id":"a1","audience":"PLAYER","text":"玩家公告","url":"https://example.com/a1","expire":"2099-01-01"},
              {"id":"a2","audience":"ADMIN","text":"管理员公告","expire":"2099-01-01"},
              {"id":"a3","audience":"ALL","text":"全员公告","expire":"2099-01-01"}
            ]
            """;

    @TempDir
    Path tempDir;

    private KilacraftAI plugin;
    private ConfigManager configManager;

    @BeforeEach
    void setUp() {
        plugin = mock(KilacraftAI.class);
        when(plugin.getDescription()).thenReturn(new PluginDescriptionFile("Kilacraft-AI", "3.0.0-test", "com.zm.kilacraftAI.KilacraftAI"));
        when(plugin.getDataFolder()).thenReturn(tempDir.toFile());
        configManager = mock(ConfigManager.class);
        when(plugin.getConfigManager()).thenReturn(configManager);
        when(configManager.isAnnouncementEnabled()).thenReturn(true);
        when(configManager.isAnnouncementPlayerMessagesEnabled()).thenReturn(true);
        when(configManager.getAnnouncementFetchIntervalMinutes()).thenReturn(60);
    }

    /**
     * 测试替身：以内存 body 替代真实 HTTP；fetchCalls 统计实际发起的网络请求次数
     */
    private static class TestableService extends AnnouncementService {
        volatile String primaryBody;
        volatile String secondaryBody;
        final AtomicInteger fetchCalls = new AtomicInteger();
        volatile long fetchDelayMs;

        TestableService(KilacraftAI plugin) {
            super(plugin);
        }

        @Override
        String fetchBody(Source source) {
            boolean isPrimary = (I18nService.isZh() ? Source.GITEE : Source.GITHUB) == source;
            fetchCalls.incrementAndGet();
            if (fetchDelayMs > 0) {
                try {
                    Thread.sleep(fetchDelayMs);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }
            return isPrimary ? primaryBody : secondaryBody;
        }
    }

    @Test
    void 解析合法条目并保留可选url() {
        List<AnnouncementMessage> result = AnnouncementService.parse(BODY);
        assertEquals(3, result.size());
        assertEquals("a1", result.get(0).id());
        assertEquals(AnnouncementMessage.Audience.PLAYER, result.get(0).audience());
        assertEquals("https://example.com/a1", result.get(0).url());
        assertNull(result.get(1).url());
        assertEquals(LocalDate.of(2099, 1, 1), result.get(0).expire());
    }

    @Test
    void 解析跳过必填缺失受众非法与日期不可解析的条目() {
        String body = """
                [
                  {"audience":"PLAYER","text":"缺id","expire":"2099-01-01"},
                  {"id":"b2","text":"缺受众","expire":"2099-01-01"},
                  {"id":"b3","audience":"WHAT","text":"受众非法","expire":"2099-01-01"},
                  {"id":"b4","audience":"PLAYER","text":"日期非法","expire":"not-a-date"},
                  {"id":"b5","audience":"PLAYER","expire":"2099-01-01"},
                  {"id":"b6","audience":"PLAYER","text":"合法保留","expire":"2099-01-01"}
                ]
                """;
        List<AnnouncementMessage> result = AnnouncementService.parse(body);
        assertEquals(1, result.size());
        assertEquals("b6", result.get(0).id());
    }

    @Test
    void 解析过滤已过期条目与当天仍有效条目() {
        String today = LocalDate.now().toString();
        String yesterday = LocalDate.now().minusDays(1).toString();
        String body = """
                [
                  {"id":"c1","audience":"ALL","text":"昨天过期","expire":"%s"},
                  {"id":"c2","audience":"ALL","text":"今天最后一天","expire":"%s"}
                ]
                """.formatted(yesterday, today);
        List<AnnouncementMessage> result = AnnouncementService.parse(body);
        assertEquals(1, result.size());
        assertEquals("c2", result.get(0).id());
    }

    @Test
    void 解析丢弃非https链接但保留文本() {
        String body = """
                [{"id":"d1","audience":"PLAYER","text":"http链接被丢弃","url":"http://insecure.example.com","expire":"2099-01-01"}]
                """;
        List<AnnouncementMessage> result = AnnouncementService.parse(body);
        assertEquals(1, result.size());
        assertNull(result.get(0).url());
    }

    @Test
    void 解析限制生效条数上限() {
        StringBuilder body = new StringBuilder("[");
        for (int i = 0; i < 30; i++) {
            if (i > 0) body.append(",");
            body.append("{\"id\":\"e").append(i).append("\",\"audience\":\"ALL\",\"text\":\"t\",\"expire\":\"2099-01-01\"}");
        }
        body.append("]");
        assertEquals(20, AnnouncementService.parse(body.toString()).size());
    }

    @Test
    void 整体不是JSON数组时返回null() {
        assertNull(AnnouncementService.parse("{\"not\":\"array\"}"));
        assertNull(AnnouncementService.parse("garbage"));
    }

    @Test
    void 刷新成功应用新数据并触发已读孤儿清理() {
        TestableService service = new TestableService(plugin);
        service.primaryBody = BODY;
        assertTrue(service.forceRefreshAsync().join());
        assertEquals(3, service.getVisible(true).size());
        assertEquals(2, service.getVisible(false).size());

        // 已读记录含失效 id → 刷新成功后被清掉（p2 行因此变空被删）
        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();
        service.pollForGreeting(p1, false);
        service.pollForGreeting(p2, true);

        String single = """
                [{"id":"a9","audience":"ALL","text":"新一条","expire":"2099-01-01"}]
                """;
        service.primaryBody = single;
        assertTrue(service.forceRefreshAsync().join());
        assertEquals(1, service.getVisible(false).size());
        assertEquals("a9", service.getVisible(false).get(0).id());
    }

    @Test
    void 拉取失败保留lastgood缓存() {
        TestableService service = new TestableService(plugin);
        service.primaryBody = BODY;
        assertTrue(service.forceRefreshAsync().join());

        service.primaryBody = null;
        service.secondaryBody = null;
        assertFalse(service.forceRefreshAsync().join());
        assertEquals(3, service.getVisible(true).size());
    }

    @Test
    void 主源失败回退备源() {
        TestableService service = new TestableService(plugin);
        service.primaryBody = null;
        service.secondaryBody = BODY;
        assertTrue(service.forceRefreshAsync().join());
        assertEquals(2, service.fetchCalls.get());
        assertEquals(3, service.getVisible(true).size());
    }

    @Test
    void TTL未过期时不重复拉取() {
        TestableService service = new TestableService(plugin);
        service.primaryBody = BODY;
        assertTrue(service.forceRefreshAsync().join());
        int calls = service.fetchCalls.get();

        assertFalse(service.maybeRefreshAsync().join());
        assertEquals(calls, service.fetchCalls.get());
    }

    @Test
    void 并发触发受singleFlight约束只拉取一次() throws Exception {
        TestableService service = new TestableService(plugin);
        service.primaryBody = null;
        service.secondaryBody = BODY;
        service.fetchDelayMs = 200;

        CountDownLatch start = new CountDownLatch(2);
        CompletableFuture<Boolean> first = CompletableFuture.supplyAsync(() -> {
            start.countDown();
            return service.forceRefreshAsync().join();
        });
        CompletableFuture<Boolean> second = CompletableFuture.supplyAsync(() -> {
            start.countDown();
            return service.forceRefreshAsync().join();
        });
        assertTrue(first.get(5, TimeUnit.SECONDS) || second.get(5, TimeUnit.SECONDS));
        // 两次并发触发只产生一轮 主源+备源 请求
        assertEquals(2, service.fetchCalls.get());
    }

    @Test
    void 问候取件按顺序可见性与已读标记工作() {
        TestableService service = new TestableService(plugin);
        service.primaryBody = BODY;
        assertTrue(service.forceRefreshAsync().join());

        UUID player = UUID.randomUUID();
        assertEquals("a1", service.pollForGreeting(player, false).orElseThrow().id());
        assertEquals("a3", service.pollForGreeting(player, false).orElseThrow().id());
        assertTrue(service.pollForGreeting(player, false).isEmpty());

        // 管理员额外可见 ADMIN 受众；取件按文件顺序（a1→a2→a3）
        UUID admin = UUID.randomUUID();
        assertEquals("a1", service.pollForGreeting(admin, true).orElseThrow().id());
        assertEquals("a2", service.pollForGreeting(admin, true).orElseThrow().id());
        assertEquals("a3", service.pollForGreeting(admin, true).orElseThrow().id());
        assertTrue(service.pollForGreeting(admin, true).isEmpty());

        // 普通玩家永远取不到 ADMIN 受众
        UUID another = UUID.randomUUID();
        assertEquals("a1", service.pollForGreeting(another, false).orElseThrow().id());
        assertEquals("a3", service.pollForGreeting(another, false).orElseThrow().id());
        assertTrue(service.pollForGreeting(another, false).isEmpty());
    }

    @Test
    void 玩家侧转达关闭时问候取件返回空() {
        when(configManager.isAnnouncementPlayerMessagesEnabled()).thenReturn(false);
        TestableService service = new TestableService(plugin);
        service.primaryBody = BODY;
        assertTrue(service.forceRefreshAsync().join());
        assertTrue(service.pollForGreeting(UUID.randomUUID(), true).isEmpty());
    }

    @Test
    void 总开关关闭时全部出口静默() {
        when(configManager.isAnnouncementEnabled()).thenReturn(false);
        TestableService service = new TestableService(plugin);
        service.primaryBody = BODY;
        assertFalse(service.forceRefreshAsync().join());
        assertTrue(service.getVisible(true).isEmpty());
        assertTrue(service.pollForGreeting(UUID.randomUUID(), true).isEmpty());
    }
}
