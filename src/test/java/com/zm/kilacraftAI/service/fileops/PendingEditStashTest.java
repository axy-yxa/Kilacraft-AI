package com.zm.kilacraftAI.service.fileops;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 待确认编辑暂存契约：put/claim 一次性取出（单槽覆盖）、过期落空返回 null、
 * 空 claim 返回 null——apply_intent「预览=应用」保证的存储底座。
 *
 * @author Zm_Mmm
 * @since 2026-08-18
 */
class PendingEditStashTest {

    @Test
    void claimIsOneShotAndOverwrites() {
        PendingEditStash stash = new PendingEditStash(() -> 300);
        UUID pid = UUID.randomUUID();

        stash.put(pid, 1L, new PendingEditStash.StashedEdit("a.yml", "old-a", "new-a"));
        stash.put(pid, 1L, new PendingEditStash.StashedEdit("b.yml", "old-b", "new-b"));

        PendingEditStash.StashedEdit first = stash.claim(pid, 1L);
        assertNotNull(first);
        assertEquals("b.yml", first.file(), "同玩家单槽，后写覆盖前写");
        assertNull(stash.claim(pid, 1L), "claim 一次性取出，二次 claim 落空");
    }

    @Test
    void expiredEntryClaimsNull() {
        PendingEditStash stash = new PendingEditStash(() -> 0);
        UUID pid = UUID.randomUUID();
        stash.put(pid, 1L, new PendingEditStash.StashedEdit("a.yml", "old", "new"));
        assertNull(stash.claim(pid, 1L), "过期条目 claim 落空（调用方走重新推导+重新预览路径）");
    }

    @Test
    void emptyClaimReturnsNull() {
        PendingEditStash stash = new PendingEditStash(() -> 300);
        assertNull(stash.claim(UUID.randomUUID(), 1L));
    }
}
