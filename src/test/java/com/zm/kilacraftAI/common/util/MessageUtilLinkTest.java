package com.zm.kilacraftAI.common.util;

import com.zm.kilacraftAI.service.output.FormattedMessage;
import net.md_5.bungee.api.ChatColor;
import net.md_5.bungee.api.chat.BaseComponent;
import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.HoverEvent;
import net.md_5.bungee.api.chat.TextComponent;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * AI 回复里的链接：只留标题与保留链接两种形态，以及聊天栏可点击组件的构造。
 *
 * <p>聊天框里纯文本地址不能点，链接必须变成带 open_url 事件的组件；其余文本的颜色码不能因此走样。</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-16
 */
class MessageUtilLinkTest {

    @Test
    @DisplayName("Markdown 链接：保留形态原样，普通形态只留标题")
    void markdownLinkKeptOrReducedToTitle() {
        FormattedMessage formatted = MessageUtil.formatMarkdown("看 [Paper 文档](https://docs.papermc.io/paper) 参考");
        assertEquals("看 Paper 文档 参考", formatted.plain());
        assertEquals("看 [Paper 文档](https://docs.papermc.io/paper) 参考", formatted.withLinks());
    }

    @Test
    @DisplayName("裸地址在两种形态里都保留，中文标点与句末标点不算地址的一部分")
    void bareUrlKeptAndTrailingPunctuationExcluded() {
        FormattedMessage formatted = MessageUtil.formatMarkdown("官网 https://papermc.io，文档 https://a.example/x。");
        assertEquals(formatted.plain(), formatted.withLinks());
        assertTrue(MessageUtil.containsLink(formatted.withLinks()));
        List<String> urls = clickedUrls(MessageUtil.toChatComponents(formatted.withLinks()));
        assertEquals(List.of("https://papermc.io", "https://a.example/x"), urls);
    }

    @Test
    @DisplayName("链接里的 * 与反引号不触发斜体、加粗与行内代码")
    void emphasisInsideLinkIsUntouched() {
        FormattedMessage formatted = MessageUtil.formatMarkdown("[a_b*c](https://a.example/p_*q) 与 `码`");
        assertEquals("a_b*c 与 §7码§r", formatted.plain());
        assertEquals("[a_b*c](https://a.example/p_*q) 与 §7码§r", formatted.withLinks());
    }

    @Test
    @DisplayName("没有链接时两种形态相同，强调符转换不变")
    void textWithoutLinksHasIdenticalForms() {
        FormattedMessage formatted = MessageUtil.formatMarkdown("**粗** *斜* `码`");
        assertEquals("§l粗§r §o斜§r §7码§r", formatted.plain());
        assertEquals(formatted.plain(), formatted.withLinks());
        assertEquals("", MessageUtil.convertMarkdownToMinecraft(""));
        assertNull(MessageUtil.convertMarkdownToMinecraft(null));
        assertFalse(MessageUtil.containsLink("普通文本"));
    }

    @Test
    @DisplayName("组件里的链接可点击打开、悬停显示地址，其余文本保留颜色码")
    void componentsCarryClickAndHover() {
        BaseComponent[] parts = MessageUtil.toChatComponents("§7[Kilacraft-AI] §f见 [文档](https://a.example/x) 之后");
        assertEquals("[Kilacraft-AI] 见 文档 之后", BaseComponent.toPlainText(parts));

        BaseComponent link = textPart(parts, "文档");
        assertEquals(ClickEvent.Action.OPEN_URL, link.getClickEvent().getAction());
        assertEquals("https://a.example/x", link.getClickEvent().getValue());
        assertEquals(HoverEvent.Action.SHOW_TEXT, link.getHoverEvent().getAction());
        assertEquals(ChatColor.AQUA, link.getColorRaw());
        assertEquals(Boolean.TRUE, link.isUnderlinedRaw());

        BaseComponent after = textPart(parts, " 之后");
        assertEquals(ChatColor.WHITE, after.getColorRaw());
        assertNull(after.isUnderlinedRaw());
        assertNull(after.getClickEvent());
    }

    @Test
    @DisplayName("链接之后的文本恢复到链接之前的样式")
    void formatIsRestoredAfterLink() {
        BaseComponent[] parts = MessageUtil.toChatComponents("§l粗 [文档](https://a.example/x) 体§r 细");

        assertEquals(Boolean.TRUE, textPart(parts, "文档").isBoldRaw());
        BaseComponent after = textPart(parts, " 体");
        assertEquals(Boolean.TRUE, after.isBoldRaw());
        assertNull(after.isUnderlinedRaw());
        assertNull(textPart(parts, " 细").isBoldRaw());
    }

    @Test
    @DisplayName("引号里的地址、加粗里的地址都能点击，地址不带收尾的标点与颜色码")
    void quotedAndEmphasizedUrlsAreClickable() {
        FormattedMessage formatted = MessageUtil.formatMarkdown("官网 \"https://a.example/x\"，或 **https://b.example/y**");
        List<String> urls = clickedUrls(MessageUtil.toChatComponents(formatted.withLinks()));
        assertEquals(List.of("https://a.example/x", "https://b.example/y"), urls);
    }

    private static BaseComponent textPart(BaseComponent[] parts, String text) {
        for (BaseComponent part : parts) {
            if (part instanceof TextComponent && ((TextComponent) part).getText().equals(text)) {
                return part;
            }
        }
        throw new AssertionError("未找到文本段「" + text + "」，实际内容：" + BaseComponent.toPlainText(parts));
    }

    private static List<String> clickedUrls(BaseComponent[] parts) {
        List<String> urls = new ArrayList<>();
        for (BaseComponent part : parts) {
            if (part.getClickEvent() != null) {
                urls.add(part.getClickEvent().getValue());
            }
        }
        return urls;
    }
}
