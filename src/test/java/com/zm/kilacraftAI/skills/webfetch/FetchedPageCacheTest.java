package com.zm.kilacraftAI.skills.webfetch;

import com.zm.kilacraftAI.skills.webfetch.FetchedPageCache.Key;
import com.zm.kilacraftAI.skills.webfetch.FetchedPageCache.Page;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 抓取页面的短时缓存：命中与过期、LRU 淘汰、读取时按当前上限截断、SSRF 开关隔离。
 *
 * @author Zm_Mmm
 * @since 2026-12-16
 */
class FetchedPageCacheTest {

    private static final Key KEY = new Key(true, "https://a.example/x");

    private long now = 1_000_000L;
    private final FetchedPageCache cache = new FetchedPageCache(() -> now);

    @Test
    @DisplayName("没存过是未命中，存过之后命中")
    void missThenHit() {
        assertNull(cache.get(KEY, 8000));
        cache.put(KEY, new Page("A", "a"), 8000);
        assertEquals(new Page("A", "a"), cache.get(KEY, 8000));
    }

    @Test
    @DisplayName("存入时按当时的上限截断，5 分钟内一直命中")
    void storedContentIsTruncatedAndStaysFresh() {
        cache.put(KEY, new Page("A", "x".repeat(100)), 40);
        now += TimeUnit.MINUTES.toMillis(5) - 1;
        assertEquals(new Page("A", "x".repeat(40)), cache.get(KEY, 8000));
    }

    @Test
    @DisplayName("超过 5 分钟即过期：视为未命中，条目被移除")
    void expiredEntriesAreMisses() {
        cache.put(KEY, new Page("A", "a"), 8000);
        now += TimeUnit.MINUTES.toMillis(5);
        assertNull(cache.get(KEY, 8000));
        now -= 1;
        assertNull(cache.get(KEY, 8000));
    }

    @Test
    @DisplayName("读取时按当前上限再截一次，服主调小配置后不会吐出更长的旧内容")
    void readHonorsTheCurrentLimit() {
        cache.put(KEY, new Page("A", "x".repeat(100)), 8000);
        assertEquals(new Page("A", "x".repeat(30)), cache.get(KEY, 30));
        assertEquals(new Page("A", ""), cache.get(KEY, 0));
    }

    @Test
    @DisplayName("最多 32 条，最近最少使用的先被淘汰")
    void lruEviction() {
        for (int i = 0; i < 32; i++) {
            cache.put(key(i), new Page("第" + i + "条", "c"), 8000);
        }
        // 访问第 0 条，让它成为最近使用
        assertEquals("第0条", cache.get(key(0), 8000).title());
        cache.put(key(32), new Page("第32条", "c"), 8000);

        assertNotNull(cache.get(key(0), 8000));
        assertNotNull(cache.get(key(32), 8000));
        assertNull(cache.get(key(1), 8000), "第 1 条应作为最久未使用被淘汰");
        assertNotNull(cache.get(key(2), 8000));
    }

    @Test
    @DisplayName("SSRF 开关不同的地址互不命中")
    void ssrfFlagIsPartOfTheKey() {
        cache.put(new Key(true, "https://a.example/x"), new Page("A", "a"), 8000);
        assertNull(cache.get(new Key(false, "https://a.example/x"), 8000));
        assertNull(cache.get(new Key(true, "https://a.example/y"), 8000));
    }

    private static Key key(int i) {
        return new Key(true, "https://a.example/" + i);
    }
}
