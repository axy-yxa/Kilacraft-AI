package com.zm.kilacraftAI.service.share;

import com.zm.kilacraftAI.common.util.MessageUtil;
import com.zm.kilacraftAI.i18n.I18nService;
import com.zm.kilacraftAI.service.conversation.ConversationManager;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BookMeta;

import java.util.ArrayList;
import java.util.List;

/**
 * 对话分享成书服务——把选中的对话消息生成一本 Written Book。
 *
 * <p>处理链路：原始内容 § 转义（防格式码注入）→ AI 消息经 Markdown 转换（聊天框同款 § 码）
 * → 按显示宽度切行（ASCII=1/CJK=2 格，跳过 § 码）→ 每 14 行一页，页眉带页码
 * （{@code §7— 第 N/M 页 —}，位置恒定不随内容不满漂移）。</p>
 *
 * <p>角色区分：玩家消息 {@code §b玩家：内容}、AI 回复 {@code §f内容}（书无气泡概念，靠颜色+前缀）。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-10
 */
public final class ShareBookService {

    /**
     * 分享内容最大页数（客户端选择时实时校验 + 服务端二次校验兜底）
     */
    public static final int MAX_PAGES = 100;
    /**
     * 每页行数上限（含页眉，MC 书页标准 14 行）
     */
    private static final int PAGE_LINES = 14;
    /**
     * 每页内容行数（页眉占 1 行）
     */
    private static final int CONTENT_LINES = PAGE_LINES - 1;
    /**
     * 每行显示宽度（格，ASCII=1 / CJK=2，MC 书页 114px 宽 / 6px 半角）
     */
    private static final int LINE_WIDTH = 18;

    private ShareBookService() {
    }

    /**
     * 生成分享书。
     *
     * @param messages 选中的对话消息（按时间顺序，仅 user/assistant 参与，其余角色忽略）
     * @return 生成的 Written Book
     * @throws ShareLimitException 内容超过 {@link #MAX_PAGES} 页上限
     */
    public static ItemStack createBook(List<ConversationManager.Message> messages) {
        // 纯逻辑（分页/切行/§转义）与 Bukkit 组装分离
        List<String> pages = buildPages(messages);
        ItemStack book = new ItemStack(Material.WRITTEN_BOOK);
        BookMeta meta = (BookMeta) book.getItemMeta();
        meta.setTitle(I18nService.tr("§d与 AI 的对话"));
        meta.setAuthor("Kilacraft-AI");
        meta.setPages(pages);
        book.setItemMeta(meta);
        return book;
    }

    /**
     * 构建书页文本（纯逻辑，无 Bukkit 依赖，与 createBook 共用）。
     * 角色格式化 + § 转义 + Markdown 转换 → 宽度切行 → 分页（页眉页码）。
     *
     * @param messages 选中的对话消息（仅 user/assistant 参与）
     * @return 书页列表（每页含页眉）
     * @throws ShareLimitException 内容超过 {@link #MAX_PAGES} 页上限或无可分享内容
     */
    public static List<String> buildPages(List<ConversationManager.Message> messages) {
        // 1. 角色格式化 + § 转义 + Markdown 转换 → 文本行（宽度切行）。
        //    行数超过 MAX_PAGES 上限即提前中止（避免恶意大 payload 全量处理后才拒绝）
        List<String> contentLines = new ArrayList<>();
        int maxLines = MAX_PAGES * CONTENT_LINES;
        for (ConversationManager.Message msg : messages) {
            if ("user".equals(msg.role)) {
                wrapByWidth(I18nService.tr("§b玩家：") + escapeFormatCodes(msg.content), contentLines, maxLines);
            } else if ("assistant".equals(msg.role)) {
                wrapByWidth("§f" + escapeFormatCodes(MessageUtil.convertMarkdownToMinecraft(msg.content)), contentLines, maxLines);
            }
            // error/command 角色不参与分享
            if (contentLines.size() > maxLines) {
                throw new ShareLimitException(I18nService.tr("分享内容超过 {} 页上限", MAX_PAGES));
            }
        }
        if (contentLines.isEmpty()) {
            throw new ShareLimitException(I18nService.tr("没有可分享的对话内容"));
        }

        // 2. 计算总页数（页眉含总页数，需两遍）
        int pageCount = (contentLines.size() + CONTENT_LINES - 1) / CONTENT_LINES;

        // 3. 组装书页（页眉 + 内容行）
        List<String> pages = new ArrayList<>(pageCount);
        for (int p = 0; p < pageCount; p++) {
            StringBuilder page = new StringBuilder();
            page.append(I18nService.tr("§7— 第 ")).append(p + 1).append('/').append(pageCount).append(I18nService.tr(" 页 —\n"));
            int start = p * CONTENT_LINES;
            int end = Math.min(start + CONTENT_LINES, contentLines.size());
            for (int i = start; i < end; i++) {
                page.append(contentLines.get(i));
                if (i < end - 1) {
                    page.append('\n');
                }
            }
            pages.add(page.toString());
        }
        return pages;
    }

    /**
     * § 转义：原始内容中的 {@code §} 转义为 {@code §§}（MC 中显示为字面 §，防格式码注入）。
     * 必须在 Markdown 转换之前执行——转换后产出的 § 码保持干净。
     */
    private static String escapeFormatCodes(String text) {
        if (text == null || text.isEmpty()) return "";
        return text.replace("§", "§§");
    }

    /**
     * 按显示宽度切行（保留显式换行 + 超宽行自动折行）。
     * 宽度计算：跳过 § 码（2 字符），CJK 判 2 格、其余 1 格。
     */
    private static void wrapByWidth(String text, List<String> out, int maxLines) {
        // 先按显式换行拆
        for (String rawLine : text.split("\n", -1)) {
            if (rawLine.isEmpty()) {
                addLine(out, "", maxLines);
                continue;
            }
            // 超宽行按 code point 折行（避免切断代理对）
            int lineWidth = 0;
            StringBuilder current = new StringBuilder();
            int i = 0;
            while (i < rawLine.length()) {
                if (rawLine.charAt(i) == '§' && i + 1 < rawLine.length()) {
                    // § 码 2 字符 0 格
                    current.append(rawLine.charAt(i)).append(rawLine.charAt(i + 1));
                    i += 2;
                    continue;
                }
                int cp = rawLine.codePointAt(i);
                int w = isWideChar(cp) ? 2 : 1;
                if (lineWidth + w > LINE_WIDTH && current.length() > 0) {
                    addLine(out, current.toString(), maxLines);
                    current.setLength(0);
                    lineWidth = 0;
                }
                current.appendCodePoint(cp);
                lineWidth += w;
                i += Character.charCount(cp);
            }
            addLine(out, current.toString(), maxLines);
        }
    }

    /**
     * 累积一行，超过 MAX_PAGES 上限即抛异常（提前中止，防恶意大 payload 全量处理）。
     */
    private static void addLine(List<String> out, String line, int maxLines) {
        if (out.size() >= maxLines) {
            throw new ShareLimitException(I18nService.tr("分享内容超过 {} 页上限", MAX_PAGES));
        }
        out.add(line);
    }

    /**
     * 全角字符判定（中文/日文假名/韩文 = 2 格，其余 = 1 格）。
     */
    private static boolean isWideChar(int cp) {
        Character.UnicodeScript script = Character.UnicodeScript.of(cp);
        return script == Character.UnicodeScript.HAN
                || script == Character.UnicodeScript.HIRAGANA
                || script == Character.UnicodeScript.KATAKANA
                || script == Character.UnicodeScript.HANGUL;
    }

    /**
     * 分享内容超限异常（超过 MAX_PAGES 页或无可分享内容）。
     */
    public static class ShareLimitException extends RuntimeException {
        public ShareLimitException(String message) {
            super(message);
        }
    }
}
