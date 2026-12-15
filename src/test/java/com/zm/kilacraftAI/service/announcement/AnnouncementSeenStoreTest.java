package com.zm.kilacraftAI.service.announcement;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 公告已读记录文件存储测试
 *
 * @author Zm_Mmm
 * @since 2026-08-16
 */
class AnnouncementSeenStoreTest {

    @TempDir
    Path tempDir;

    @Test
    void 落盘后重新加载能恢复已读状态() {
        AnnouncementSeenStore store = new AnnouncementSeenStore(tempDir);
        UUID player = UUID.randomUUID();
        store.markAndPersist(player, "a1");
        store.markAndPersist(player, "a2");
        assertTrue(store.hasSeen(player, "a1"));
        assertTrue(store.hasSeen(player, "a2"));

        AnnouncementSeenStore reloaded = new AnnouncementSeenStore(tempDir);
        reloaded.load();
        assertTrue(reloaded.hasSeen(player, "a1"));
        assertTrue(reloaded.hasSeen(player, "a2"));
        assertEquals(1, reloaded.playerCount());
    }

    @Test
    void 文件损坏时按空缓存降级不抛异常() throws Exception {
        Files.writeString(tempDir.resolve("announcements-seen.json"), "!!!not-json!!!", StandardCharsets.UTF_8);
        AnnouncementSeenStore store = new AnnouncementSeenStore(tempDir);
        store.load();
        assertFalse(store.hasSeen(UUID.randomUUID(), "a1"));
        assertEquals(0, store.playerCount());
    }

    @Test
    void 清理会删除孤儿id并删除因此变空的玩家行() {
        AnnouncementSeenStore store = new AnnouncementSeenStore(tempDir);
        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();
        store.markAndPersist(p1, "a1");
        store.markAndPersist(p1, "a2");
        store.markAndPersist(p2, "a2");
        assertEquals(2, store.playerCount());

        store.cleanup(Set.of("a1"));

        assertTrue(store.hasSeen(p1, "a1"));
        assertFalse(store.hasSeen(p1, "a2"));
        assertEquals(1, store.playerCount());

        AnnouncementSeenStore reloaded = new AnnouncementSeenStore(tempDir);
        reloaded.load();
        assertTrue(reloaded.hasSeen(p1, "a1"));
        assertFalse(reloaded.hasSeen(p1, "a2"));
        assertFalse(reloaded.hasSeen(p2, "a2"));
    }

    @Test
    void 未记录的玩家与id返回未读() {
        AnnouncementSeenStore store = new AnnouncementSeenStore(tempDir);
        assertFalse(store.hasSeen(UUID.randomUUID(), "anything"));
        UUID player = UUID.randomUUID();
        store.markAndPersist(player, "a1");
        assertFalse(store.hasSeen(player, "a9"));
    }
}
