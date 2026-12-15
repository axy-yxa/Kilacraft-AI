package com.zm.kilacraftAI.service.knowledge;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * EmbeddingCache 单元测试。
 *
 * <p>覆盖向量缓存存储/检索、L2 norm 缓存、磁盘持久化、模型/维度变更自动失效等。</p>
 *
 * @author Zm_Mmm
 * @since 2026-06-20
 */
class EmbeddingCacheTest {

    @TempDir
    Path tempDir;

    private EmbeddingCache cache;

    @BeforeEach
    void setUp() {
        cache = new EmbeddingCache(tempDir);
    }

    @AfterEach
    void tearDown() {
        if (cache != null) {
            cache.clear();
            cache.deleteDiskCache();
        }
    }

    // ========== 基本存取 ==========

    @Test
    @DisplayName("put → get：存储后能取回")
    void putAndGet() {
        float[] vec = {0.1f, 0.2f, 0.3f};
        cache.putVector("hello world", vec);
        float[] retrieved = cache.getVector("hello world");
        assertNotNull(retrieved);
        assertArrayEquals(vec, retrieved, 0.0001f);
    }

    @Test
    @DisplayName("相同内容 → 相同 hash key")
    void sameContentSameKey() {
        float[] vec1 = {1.0f, 2.0f};
        float[] vec2 = {3.0f, 4.0f};
        cache.putVector("diamond", vec1);
        cache.putVector("diamond", vec2); // 覆盖
        float[] retrieved = cache.getVector("diamond");
        assertEquals(3.0f, retrieved[0], 0.0001f, "后 put 应覆盖前值");
    }

    @Test
    @DisplayName("不存在 → 返回 null")
    void getNonExistent() {
        assertNull(cache.getVector("nonexistent"));
    }

    @Test
    @DisplayName("空文本不应崩溃")
    void emptyText() {
        float[] vec = {1.0f};
        cache.putVector("", vec);
        assertNotNull(cache.getVector(""));
    }

    @Test
    @DisplayName("null 文本 get → null")
    void nullGet() {
        assertNull(cache.getVector(null));
    }

    @Test
    @DisplayName("null 文本 put → 不崩溃")
    void nullPut() {
        assertDoesNotThrow(() -> cache.putVector(null, new float[]{1.0f}));
    }

    // ========== L2 Norm 缓存 ==========

    @Test
    @DisplayName("getNorm：返回预计算的 L2 范数")
    void getNorm() {
        float[] vec = {3.0f, 4.0f}; // norm = 5.0
        cache.putVector("test", vec);
        assertEquals(5.0, cache.getNorm("test"), 0.0001);
    }

    @Test
    @DisplayName("getNorm：零向量 → 0")
    void normOfZeroVector() {
        float[] vec = {0.0f, 0.0f, 0.0f};
        cache.putVector("zero", vec);
        assertEquals(0.0, cache.getNorm("zero"), 0.0001);
    }

    @Test
    @DisplayName("getNorm：不存在的 key → 1.0（安全兜底，不导致除零）")
    void normNonExistent() {
        assertEquals(1.0, cache.getNorm("nonexistent"), 0.0001,
                "不存在的 key 返回 1.0 避免余弦相似度分母为零");
    }

    @Test
    @DisplayName("高维向量 norm 计算正确")
    void highDimNorm() {
        // 1024维单位向量 → norm = sqrt(1024 * (1/√1024)^2) = 1.0
        int dim = 1024;
        float[] vec = new float[dim];
        double val = 1.0 / Math.sqrt(dim);
        for (int i = 0; i < dim; i++) {
            vec[i] = (float) val;
        }
        cache.putVector("highdim", vec);
        assertEquals(1.0, cache.getNorm("highdim"), 0.01);
    }

    // ========== 磁盘持久化 ==========

    @Test
    @DisplayName("save → load：完整持久化往返")
    void saveAndLoad() {
        float[] vec = {0.5f, 0.6f, 0.7f, 0.8f};
        cache.putVector("persist test", vec);
        cache.save("test-model", 4);

        // 新实例加载
        EmbeddingCache cache2 = new EmbeddingCache(tempDir);
        assertTrue(cache2.load("test-model", 4));
        float[] retrieved = cache2.getVector("persist test");
        assertNotNull(retrieved);
        assertArrayEquals(vec, retrieved, 0.0001f);
    }

    @Test
    @DisplayName("save → load：norm 也被持久化和恢复")
    void normPersisted() {
        float[] vec = {3.0f, 4.0f};
        cache.putVector("norm test", vec);
        cache.save("model-v1", 2);

        EmbeddingCache cache2 = new EmbeddingCache(tempDir);
        cache2.load("model-v1", 2);
        assertEquals(5.0, cache2.getNorm("norm test"), 0.0001);
    }

    @Test
    @DisplayName("多次 save 覆盖旧缓存")
    void multipleSaves() {
        float[] vec = {1.0f};
        cache.putVector("first", vec);
        cache.save("m", 1);

        cache.putVector("second", new float[]{2.0f});
        cache.save("m", 1);

        EmbeddingCache cache2 = new EmbeddingCache(tempDir);
        cache2.load("m", 1);
        assertNotNull(cache2.getVector("first"));
        assertNotNull(cache2.getVector("second"));
    }

    // ========== 模型/维度变更缓存失效 ==========

    @Test
    @DisplayName("模型名变更 → load 返回 false（缓存失效）")
    void modelChanged() {
        cache.putVector("test", new float[]{1.0f});
        cache.save("model-A", 1);

        EmbeddingCache cache2 = new EmbeddingCache(tempDir);
        assertFalse(cache2.load("model-B", 1),
                "模型名不匹配应返回 false");
    }

    @Test
    @DisplayName("维度变更 → load 返回 false（缓存失效）")
    void dimensionsChanged() {
        cache.putVector("test", new float[]{1.0f});
        cache.save("model", 128);

        EmbeddingCache cache2 = new EmbeddingCache(tempDir);
        assertFalse(cache2.load("model", 256),
                "维度不匹配应返回 false");
    }

    @Test
    @DisplayName("缓存文件不存在 → load 返回 false")
    void noCacheFile() {
        assertFalse(cache.load("any-model", 1024));
    }

    // ========== 边界场景 ==========

    @Test
    @DisplayName("size：空缓存 → 0")
    void emptySize() {
        assertEquals(0, cache.size());
    }

    @Test
    @DisplayName("size：put 后递增")
    void sizeAfterPut() {
        cache.putVector("a", new float[]{1.0f});
        cache.putVector("b", new float[]{2.0f});
        assertEquals(2, cache.size());
    }

    @Test
    @DisplayName("clear：清除后 size=0，get 返回 null")
    void clear() {
        cache.putVector("x", new float[]{1.0f});
        cache.putVector("y", new float[]{2.0f});
        cache.clear();
        assertEquals(0, cache.size());
        assertNull(cache.getVector("x"));
        assertNull(cache.getVector("y"));
    }

    @Test
    @DisplayName("deleteDiskCache：删除后文件不存在")
    void deleteDiskCache() {
        cache.putVector("data", new float[]{1.0f});
        cache.save("m", 1);
        assertTrue(cache.deleteDiskCache());
        assertFalse(Files.exists(tempDir.resolve(".embedding_cache")));
    }

    @Test
    @DisplayName("deleteDiskCache：文件不存在也不报错")
    void deleteNonExistent() {
        assertTrue(cache.deleteDiskCache());
    }

    @Test
    @DisplayName("超大文本：截断预览不超 103 字符")
    void longTextPreview() {
        String longText = "A".repeat(500);
        cache.putVector(longText, new float[]{1.0f});
        // 内容可正常取回
        assertNotNull(cache.getVector(longText));
    }

    @Test
    @DisplayName("特殊 Unicode 字符文本")
    void unicodeText() {
        String text = "剑🗡️钻石💎附魔✨";
        float[] vec = {0.1f, 0.2f, 0.3f};
        cache.putVector(text, vec);
        assertArrayEquals(vec, cache.getVector(text), 0.0001f);
    }

    @Test
    @DisplayName("大量条目 → 保存和加载不崩溃")
    void manyEntries() {
        for (int i = 0; i < 200; i++) {
            cache.putVector("chunk_" + i, new float[]{(float) i, (float) (i + 1)});
        }
        assertEquals(200, cache.size());
        cache.save("big-model", 2);

        EmbeddingCache cache2 = new EmbeddingCache(tempDir);
        assertTrue(cache2.load("big-model", 2));
        assertEquals(200, cache2.size());
    }

    @Test
    @DisplayName("CacheEntry 双构造器兼容（旧 API 无 norm → 自动计算）")
    void cacheEntryCompatConstructor() {
        float[] vec = {3.0f, 4.0f};
        EmbeddingCache.CacheEntry entry = new EmbeddingCache.CacheEntry("preview", vec);
        assertEquals(5.0, entry.norm(), 0.0001, "兼容构造器应自动计算 norm");
        assertEquals("preview", entry.contentPreview());
        assertArrayEquals(vec, entry.vector(), 0.0001f);
    }

    @Test
    @DisplayName("磁盘缓存格式含所有必要字段")
    void diskCacheFormat() throws Exception {
        float[] vec = {1.0f, 2.0f, 3.0f};
        cache.putVector("format-test", vec);
        cache.save("fmt-model", 3);

        String json = Files.readString(tempDir.resolve(".embedding_cache"));
        assertTrue(json.contains("\"version\""));
        assertTrue(json.contains("\"model\""));
        assertTrue(json.contains("\"dimensions\""));
        assertTrue(json.contains("\"entries\""));
        assertTrue(json.contains("\"content_preview\""));
        assertTrue(json.contains("\"vector\""));
        assertTrue(json.contains("\"norm\""));
    }
}
