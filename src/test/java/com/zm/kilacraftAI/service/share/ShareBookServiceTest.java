package com.zm.kilacraftAI.service.share;

import com.zm.kilacraftAI.service.conversation.ConversationManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ShareBookService 单元测试——分页算法/宽度切行/§转义/100 页上限。
 *
 * <p>全部走 {@link ShareBookService#buildPages}（纯逻辑，无 Bukkit 依赖）。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-10
 */
class ShareBookServiceTest {

    private List<ConversationManager.Message> messages(ConversationManager.Message... msgs) {
        return new ArrayList<>(Arrays.asList(msgs));
    }

    private ConversationManager.Message user(String content) {
        return new ConversationManager.Message("user", content);
    }

    private ConversationManager.Message assistant(String content) {
        return new ConversationManager.Message("assistant", content);
    }

    // ==================== 基础成书 ====================

    @Test
    @DisplayName("基础分享产出页列表")
    void buildPagesBasic() {
        List<String> pages = ShareBookService.buildPages(messages(user("你好"), assistant("你好呀！")));
        assertFalse(pages.isEmpty());
        assertTrue(pages.get(0).contains("你好"));
    }

    @Test
    @DisplayName("角色区分：玩家消息带 §b 前缀，AI 回复带 §f 前缀")
    void rolePrefix() {
        // 用短消息避免触发宽度折行（"你的背包有 5 个物品" 19 格 > 18 会被折行，跨行断言会失败）
        List<String> pages = ShareBookService.buildPages(messages(user("查背包"), assistant("你好呀")));
        assertTrue(pages.get(0).contains("§b玩家：查背包"), "玩家消息应带 §b 前缀");
        assertTrue(pages.get(0).contains("§f你好呀"), "AI 回复应带 §f 前缀");
    }

    @Test
    @DisplayName("error/command 角色不参与分享")
    void nonShareableRolesSkipped() {
        List<String> pages = ShareBookService.buildPages(messages(
                new ConversationManager.Message("error", "错误消息"),
                new ConversationManager.Message("command", "命令输出"),
                user("正常消息")));
        assertFalse(pages.get(0).contains("错误消息"));
        assertFalse(pages.get(0).contains("命令输出"));
        assertTrue(pages.get(0).contains("正常消息"));
    }

    @Test
    @DisplayName("无可分享内容抛 ShareLimitException")
    void emptyContentThrows() {
        assertThrows(ShareBookService.ShareLimitException.class,
                () -> ShareBookService.buildPages(messages(new ConversationManager.Message("error", "只有错误"))));
    }

    // ==================== § 转义 ====================

    @Test
    @DisplayName("原始内容中的 § 转义为 §§（防格式码注入）")
    void escapeFormatCodes() {
        List<String> pages = ShareBookService.buildPages(messages(user("价格是 §c100 金币")));
        String page = pages.get(0);
        // 转义后：§c → §§c（注意 "§§c100" 的子串天然包含 "§c100"——子串匹配无法区分，
        // 用"前缀拼接后"的完整形态断言：玩家前缀 + 内容之间不应出现裸 §c 格式码）
        assertTrue(page.contains("§§c"), "§ 应被转义为 §§，实际: " + page);
        assertFalse(page.contains("玩家：§c100"), "玩家前缀后不应出现裸 §c 格式码，实际: " + page);
    }

    // ==================== 分页 ====================

    @Test
    @DisplayName("页眉页码：第 N/M 页格式")
    void pageHeader() {
        List<ConversationManager.Message> msgs = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            msgs.add(user("第 " + i + " 条消息内容"));
        }
        List<String> pages = ShareBookService.buildPages(msgs);
        assertTrue(pages.size() >= 2, "30 条消息应分多页");
        assertTrue(pages.get(0).startsWith("§7— 第 1/" + pages.size() + " 页 —"),
                "页眉应为 §7— 第 1/N 页 —，实际: " + pages.get(0).substring(0, Math.min(20, pages.get(0).length())));
    }

    @Test
    @DisplayName("每页行数 ≤ 14（含页眉）")
    void pageLineLimit() {
        List<ConversationManager.Message> msgs = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            msgs.add(user("很长的消息内容，用于撑满行数限制 " + i));
        }
        List<String> pages = ShareBookService.buildPages(msgs);
        for (String page : pages) {
            int lines = page.split("\n", -1).length;
            assertTrue(lines <= 14, "每页行数应 ≤14，实际 " + lines);
        }
    }

    @Test
    @DisplayName("超长行按显示宽度折行（不溢出单行）")
    void wrapLongLines() {
        StringBuilder longText = new StringBuilder();
        for (int i = 0; i < 100; i++) longText.append('a');
        List<String> pages = ShareBookService.buildPages(messages(user(longText.toString())));
        for (String page : pages) {
            for (String line : page.split("\n", -1)) {
                assertTrue(displayWidth(line) <= 18, "行显示宽度应 ≤18，实际 " + displayWidth(line));
            }
        }
    }

    @Test
    @DisplayName("100 页上限：超限抛 ShareLimitException")
    void pageLimitExceeded() {
        List<ConversationManager.Message> msgs = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            msgs.add(user("消息 " + i + " " + "很长很长的内容".repeat(20)));
        }
        assertThrows(ShareBookService.ShareLimitException.class,
                () -> ShareBookService.buildPages(msgs));
    }

    // ==================== 宽度计算辅助（与实现同规则） ====================

    private int displayWidth(String s) {
        int width = 0;
        int i = 0;
        while (i < s.length()) {
            if (s.charAt(i) == '§' && i + 1 < s.length()) {
                i += 2;
                continue;
            }
            int cp = s.codePointAt(i);
            width += isWide(cp) ? 2 : 1;
            i += Character.charCount(cp);
        }
        return width;
    }

    private boolean isWide(int cp) {
        Character.UnicodeScript script = Character.UnicodeScript.of(cp);
        return script == Character.UnicodeScript.HAN
                || script == Character.UnicodeScript.HIRAGANA
                || script == Character.UnicodeScript.KATAKANA
                || script == Character.UnicodeScript.HANGUL;
    }
}
