package com.zm.kilacraftAI.skills.webfetch;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * 抓取成功页面的短时缓存：追问同一页面时不必重新抓取。
 *
 * <p>访问序 LRU，条数与单条长度都有上限，内存占用可预期。缓存键带上 SSRF 开关，
 * 服主切换开关后不会跨模式命中旧内容。</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-16
 */
final class FetchedPageCache {

    private static final int MAX_ENTRIES = 32;
    private static final long TTL_MILLIS = TimeUnit.MINUTES.toMillis(5);

    /**
     * 页面标题与已按上限截断的正文
     */
    record Page(String title, String content) {
    }

    /**
     * 缓存键：同一个地址在 SSRF 开关不同时视为不同页面
     */
    record Key(boolean ssrfEnabled, String url) {
    }

    private record StoredPage(Page page, long storedAt) {
    }

    private final LinkedHashMap<Key, StoredPage> pages = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Key, StoredPage> eldest) {
            return size() > MAX_ENTRIES;
        }
    };
    private final LongSupplier clock;

    FetchedPageCache(LongSupplier clock) {
        this.clock = clock;
    }

    /**
     * 取页面；已过期的条目顺手移除并视为未命中
     *
     * @param maxChars 当前生效的正文上限：返回前再截一次，服主调小配置后不会吐出更长的旧内容
     * @return 命中的页面，没有则为 null
     */
    synchronized Page get(Key key, int maxChars) {
        StoredPage stored = pages.get(key);
        if (stored == null) {
            return null;
        }
        if (clock.getAsLong() - stored.storedAt() >= TTL_MILLIS) {
            pages.remove(key);
            return null;
        }
        return new Page(stored.page().title(), truncate(stored.page().content(), maxChars));
    }

    /**
     * 存入页面，正文按当时的上限截断
     */
    synchronized void put(Key key, Page page, int maxChars) {
        pages.put(key, new StoredPage(new Page(page.title(), truncate(page.content(), maxChars)), clock.getAsLong()));
    }

    private static String truncate(String text, int maxChars) {
        if (maxChars <= 0) {
            return "";
        }
        return text.length() > maxChars ? text.substring(0, maxChars) : text;
    }
}
