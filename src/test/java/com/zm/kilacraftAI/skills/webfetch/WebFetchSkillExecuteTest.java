package com.zm.kilacraftAI.skills.webfetch;

import com.sun.net.httpserver.HttpServer;
import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.config.WebConfigManager;
import com.zm.kilacraftAI.llm.GenericLLMProvider;
import com.zm.kilacraftAI.llm.LLMManager;
import com.zm.kilacraftAI.skills.framework.SkillContext;
import com.zm.kilacraftAI.skills.framework.SkillResult;
import com.zm.kilacraftAI.skills.framework.SkillStatus;
import okhttp3.OkHttpClient;
import org.bukkit.entity.Player;
import org.bukkit.plugin.PluginDescriptionFile;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * 网页抓取技能的执行链路：并发抓多个地址、部分失败、页面缓存命中、非法入参的提示。
 *
 * <p>用本机的临时 HTTP 服务当目标；路径里带每次测试唯一的记号，避免撞上别的测试留下的页面缓存。</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-16
 */
class WebFetchSkillExecuteTest {

    private HttpServer server;
    private String base;
    private final Map<String, AtomicInteger> hits = new ConcurrentHashMap<>();
    private Field instanceField;
    private Player player;
    private WebFetchSkill skill;

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String page = path.substring(path.lastIndexOf('/') + 1);
            hits.computeIfAbsent(page, k -> new AtomicInteger()).incrementAndGet();
            switch (page) {
                case "a" -> respond(exchange, 200, "<html><head><title>Page A</title></head><body><p>bodyA</p></body></html>");
                case "b" -> respond(exchange, 200, "<html><head><title>Page B</title></head><body><p>bodyB</p></body></html>");
                default -> respond(exchange, 404, "not found");
            }
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort() + "/" + UUID.randomUUID();

        KilacraftAI plugin = mock(KilacraftAI.class);
        when(plugin.getLogger()).thenReturn(Logger.getLogger("test"));
        PluginDescriptionFile description = mock(PluginDescriptionFile.class);
        when(description.getVersion()).thenReturn("test");
        when(plugin.getDescription()).thenReturn(description);
        WebConfigManager cm = mock(WebConfigManager.class);
        when(cm.isFetchEnabled()).thenReturn(true);
        when(cm.getFetchTimeoutSeconds()).thenReturn(10);
        // SSRF 防护开着会拒绝回环地址，测试目标正是本机
        when(cm.isFetchSsrfProtection()).thenReturn(false);
        when(cm.getFetchMaxTextChars()).thenReturn(8000);
        when(cm.getFetchMaxBodySizeMb()).thenReturn(2);
        when(plugin.getWebConfigManager()).thenReturn(cm);
        GenericLLMProvider llmProvider = mock(GenericLLMProvider.class);
        when(llmProvider.getSharedHttpClient()).thenReturn(new OkHttpClient());
        LLMManager llmManager = mock(LLMManager.class);
        when(llmManager.getCurrentProvider()).thenReturn(llmProvider);
        when(plugin.getLlmManager()).thenReturn(llmManager);
        // 抓取跑在 I/O 线程池上，Mockito 的静态替身只对当前线程生效，这里直接把插件单例指向替身
        instanceField = KilacraftAI.class.getDeclaredField("instance");
        instanceField.setAccessible(true);
        instanceField.set(null, plugin);

        player = mock(Player.class);
        when(player.hasPermission(anyString())).thenReturn(true);
        skill = new WebFetchSkill();
    }

    @AfterEach
    void tearDown() throws IllegalAccessException {
        instanceField.set(null, null);
        server.stop(0);
    }

    @Test
    @DisplayName("一条消息里三个链接：两页成功一页 404，整体成功并附失败清单；再问同一页时命中缓存")
    void multiUrlFetchWithPartialFailureThenCacheHit() {
        SkillResult multi = skill.execute(context(base + "/a\n" + base + "/b " + base + "/c")).join();

        assertTrue(multi.isSuccess(), multi.getMessage());
        assertEquals(SkillStatus.SUCCESS, multi.getStatus());
        assertEquals(String.join("\n",
                "已抓取 2 个网页：",
                "[1] Page A",
                "---",
                "bodyA",
                "",
                "[2] Page B",
                "---",
                "bodyB",
                "",
                "以下地址抓取失败：",
                "- " + base + "/c：网页抓取失败，HTTP 404"), multi.getMessage());
        assertEquals(1, hits.get("a").get());
        assertEquals(1, hits.get("b").get());
        assertEquals(1, hits.get("c").get());

        SkillResult again = skill.execute(context(base + "/a")).join();

        assertTrue(again.isSuccess());
        assertEquals("已抓取网页: Page A\n---\nbodyA", again.getMessage());
        assertEquals(1, hits.get("a").get(), "第二次问同一页不应再对外请求");
    }

    @Test
    @DisplayName("没给链接时请玩家补充；只给裸域名时说明缺少协议")
    void invalidInputIsExplained() {
        SkillResult blank = skill.execute(context("  ")).join();
        assertFalse(blank.isSuccess());
        assertEquals(SkillStatus.NEED_INFO, blank.getStatus());
        assertEquals("请提供你想查看的网页链接", blank.getMessage());

        SkillResult bare = skill.execute(context("example.com")).join();
        assertFalse(bare.isSuccess());
        assertEquals("SSRF 防护：URL 缺少协议 example.com", bare.getMessage());
    }

    private SkillContext context(String url) {
        return new SkillContext(player, "fetch", Map.of("url", url));
    }

    private static void respond(com.sun.net.httpserver.HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
