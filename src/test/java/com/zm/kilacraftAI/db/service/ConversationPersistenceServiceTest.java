package com.zm.kilacraftAI.db.service;

import com.zm.kilacraftAI.service.conversation.ConversationManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.Deque;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ConversationPersistenceService 单元测试（流程驱动 F1/F9：历史合并 + 自引用保护）。
 *
 * <p>Tier 1，零 Mock。mergeLoadedHistory 是 public static 纯逻辑。</p>
 *
 * @author Zm_Mmm
 * @since 2026-06-16
 */
class ConversationPersistenceServiceTest {

    private Deque<ConversationManager.Message> deq(ConversationManager.Message... msgs) {
        Deque<ConversationManager.Message> d = new ArrayDeque<>();
        for (var m : msgs) d.add(m);
        return d;
    }

    private ConversationManager.Message msg(String role, String content) {
        return new ConversationManager.Message(role, content);
    }

    // ========== mergeLoadedHistory ==========

    @Test
    @DisplayName("loadedHistory=null → 不修改 playerHistory")
    void mergeNullLoaded() {
        Deque<ConversationManager.Message> player = deq(msg("user", "hello"));
        ConversationPersistenceService.mergeLoadedHistory(null, player);
        assertEquals(1, player.size());
        assertEquals("hello", player.peekFirst().content);
    }

    @Test
    @DisplayName("loadedHistory 为空 → 不修改 playerHistory")
    void mergeEmptyLoaded() {
        Deque<ConversationManager.Message> player = deq(msg("user", "hello"));
        ConversationPersistenceService.mergeLoadedHistory(new ArrayDeque<>(), player);
        assertEquals(1, player.size());
    }

    @Test
    @DisplayName("playerHistory=null → 直接返回")
    void mergeNullPlayer() {
        assertDoesNotThrow(() -> ConversationPersistenceService.mergeLoadedHistory(
            deq(msg("user", "db")), null));
    }

    @Test
    @DisplayName("自引用保护：loadedHistory == playerHistory → 不操作（防止 clear 清空自身）")
    void mergeSameReference() {
        Deque<ConversationManager.Message> same = deq(msg("user", "hello"), msg("assistant", "hi"));
        int sizeBefore = same.size();
        ConversationPersistenceService.mergeLoadedHistory(same, same);
        assertEquals(sizeBefore, same.size(), "自引用时不应修改");
    }

    @Test
    @DisplayName("合并：DB 历史替换 playerHistory 内容（player 原内容被清空）")
    void normalMerge() {
        Deque<ConversationManager.Message> loaded = deq(
            msg("user", "db_user1"), msg("assistant", "db_ai1"));
        Deque<ConversationManager.Message> player = deq(
            msg("user", "memory_user"), msg("assistant", "memory_ai"));

        ConversationPersistenceService.mergeLoadedHistory(loaded, player);

        // player 原内容被清空，仅保留 loaded 的历史
        assertEquals(2, player.size());
        assertEquals("db_user1", player.pollFirst().content);
        assertEquals("db_ai1", player.pollFirst().content);
    }

    @Test
    @DisplayName("playerHistory 为空时 → 仅加载 DB 历史")
    void mergeEmptyPlayer() {
        Deque<ConversationManager.Message> loaded = deq(
            msg("user", "db1"), msg("assistant", "db2"));
        Deque<ConversationManager.Message> player = new ArrayDeque<>();

        ConversationPersistenceService.mergeLoadedHistory(loaded, player);
        assertEquals(2, player.size());
        assertEquals("db1", player.pollFirst().content);
    }

    @Test
    @DisplayName("playerHistory 只有 1 条 → 合并后被 DB 历史替换")
    void mergeSinglePlayerEntry() {
        Deque<ConversationManager.Message> loaded = deq(msg("user", "from_db"));
        Deque<ConversationManager.Message> player = deq(msg("user", "live_msg"));

        ConversationPersistenceService.mergeLoadedHistory(loaded, player);
        assertEquals(1, player.size());
        assertEquals("from_db", player.pollFirst().content);
    }
}
