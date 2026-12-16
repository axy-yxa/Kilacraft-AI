package com.zm.kilacraftAI.common.util;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.enums.OutputChannelEnum;
import com.zm.kilacraftAI.config.OutputConfigManager;
import com.zm.kilacraftAI.service.output.FormattedMessage;
import net.md_5.bungee.api.ChatColor;
import net.md_5.bungee.api.chat.BaseComponent;
import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.ComponentBuilder;
import net.md_5.bungee.api.chat.HoverEvent;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 消息格式化工具类
 * 用于统一管理 AI 相关的消息格式
 *
 * @author Zm_Mmm
 * @since 2026-03-25
 */
public class MessageUtil {

    /**
     * 获取 AI 消息前缀
     *
     * @return 配置的前缀字符串（包含颜色代码）
     */
    public static String getAIPrefix() {
        KilacraftAI plugin = KilacraftAI.getInstance();
        if (plugin == null || plugin.getConfigManager() == null) {
            return "§7[Kilacraft-AI] §f"; // 默认前缀
        }
        return plugin.getConfigManager().getAiPrefix();
    }

    /**
     * 获取 AI 名称（从配置文件直接读取）
     *
     * @return AI 名称
     */
    public static String getAIName() {
        KilacraftAI plugin = KilacraftAI.getInstance();
        if (plugin == null || plugin.getConfigManager() == null) {
            return "Kilacraft-AI"; // 默认值
        }
        return plugin.getConfigManager().getAiName();
    }

    /**
     * 获取"正在思考"提示文本
     *
     * @return 配置的思考中文本
     */
    public static String getThinkingMessage() {
        return KilacraftAI.getInstance().getConfigManager().getThinkingMessage();
    }

    /**
     * 获取完整的"正在思考"消息（带前缀）
     *
     * @return 完整的消息字符串
     */
    public static String getFullThinkingMessage() {
        return getAIPrefix() + getThinkingMessage();
    }

    /**
     * 向玩家发送“正在思考”消息
     *
     * <p>与 AI 输出管线联动，支持配置化的输出载体（CHAT/ACTION_BAR/BOSS_BAR/TITLE）。</p>
     * <p>如果启用流式输出，则显示流式占位符（由 StreamOutputManager 管理）。</p>
     *
     * @param player 玩家对象
     */
    public static void sendThinkingMessage(Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }

        KilacraftAI plugin = KilacraftAI.getInstance();
        if (plugin == null) {
            // 降级处理：直接发送到 CHAT
            player.sendMessage(getFullThinkingMessage());
            return;
        }

        OutputConfigManager outputConfigManager = plugin.getConfigManager().getOutputConfigManager();

        // 如果启用流式输出，立即显示流式占位符（窗口期管理）
        if (outputConfigManager.isStreamEnabled()) {
            OutputChannelEnum channel = outputConfigManager.getThinkingChannel();
            plugin.getStreamOutputManager().startGeneration(player, channel, false);
            return;
        }

        // 使用配置的“正在思考”输出载体发送消息
        OutputChannelEnum channel = outputConfigManager.getThinkingChannel();
        String message = getFullThinkingMessage();

        // 通过 AIResponsePipeline 发送思考消息（使用动态配置的载体）
        plugin.getResponsePipeline().sendThinking(player, message, channel);
    }

    /**
     * 获取"正在联网搜索"提示文本
     *
     * @return 配置的搜索中文本（留空表示不提示）
     */
    public static String getSearchingMessage() {
        return KilacraftAI.getInstance().getConfigManager().getSearchingMessage();
    }

    /**
     * 向玩家发送一行状态提示（如「正在联网搜索」）
     *
     * <p>开启流式输出时，它替换当前的流式占位符，下一个正文片段到来后自然被覆盖；
     * 未开启时，它是一行独立的状态消息，发到「正在思考」所在的载体。</p>
     *
     * @param player  玩家对象
     * @param message 完整的状态消息（带前缀）；为空则不输出
     */
    public static void sendThinkingMessage(Player player, String message) {
        if (player == null || !player.isOnline() || message == null || message.isBlank()) {
            return;
        }

        KilacraftAI plugin = KilacraftAI.getInstance();
        if (plugin == null) {
            player.sendMessage(message);
            return;
        }

        OutputConfigManager outputConfigManager = plugin.getConfigManager().getOutputConfigManager();
        OutputChannelEnum channel = outputConfigManager.getThinkingChannel();

        if (outputConfigManager.isStreamEnabled()) {
            plugin.getStreamOutputManager().showStatus(player, message, channel);
        } else {
            plugin.getResponsePipeline().sendThinking(player, message, channel);
        }
    }

    // Markdown 加粗匹配模式：**text**
    private static final Pattern MARKDOWN_BOLD = Pattern.compile("\\*\\*(.+?)\\*\\*");
    // Markdown 斜体匹配模式：*text*
    private static final Pattern MARKDOWN_ITALIC = Pattern.compile("(?<!\\*)\\*(?!\\*)(.+?)(?<!\\*)\\*(?!\\*)");
    // Markdown 行内代码匹配模式：`text`
    private static final Pattern MARKDOWN_CODE = Pattern.compile("`(.+?)`");
    // 链接：Markdown 链接 [标题](地址)，或前面不是括号、等号、方括号的裸地址。
    // 地址到空白、颜色码、尖括号、引号、各类括号与中文标点为止，句末标点不属于地址
    private static final Pattern LINK_PATTERN = Pattern.compile("\\[([^\\]\\n]+?)\\]\\((https?://[^\\s)\\]]+)\\)|(?<![\\(=\\]\\)])(https?://[^\\s<>\"\\[\\]{}|\\\\^`§，。；：！？、（）【】《》“”‘’]+(?<![.,;:!?*。，；：！？]))");
    // 链接在强调符转换期间占位用的私用区字符，正常文本里不会出现
    private static final Pattern LINK_TOKEN = Pattern.compile("\uE000(\\d+)\uE001");
    private static final char COLOR_CHAR = '§';
    private static final String COLOR_CODES = "0123456789abcdef";
    private static final String STYLE_CODES = "klmno";
    private static final ChatColor LINK_COLOR = ChatColor.AQUA;

    /**
     * 将 Markdown 格式转换为 Minecraft 颜色代码
     *
     * <p>转换规则：
     * <ul>
     *   <li>**text** → §ltext§r（加粗）
     *   <li>*text* → §otext§r（斜体，避免与加粗冲突）
     *   <li>`text` → §7text§r（灰色，模拟代码样式）
     *   <li>[text](地址) → text（只保留标题）
     * </ul>
     *
     * @param message 包含 Markdown 格式的原始消息
     * @return 转换后的 Minecraft 颜色代码消息
     */
    public static String convertMarkdownToMinecraft(String message) {
        if (message == null) {
            return null;
        }
        return formatMarkdown(message).plain();
    }

    /**
     * 将 Markdown 格式转换为 Minecraft 颜色代码，同时给出保留链接的形态。
     *
     * <p>链接先用占位符保护起来再转换强调符，地址与标题里的 {@code *}、反引号不会被误处理。</p>
     *
     * @param message 包含 Markdown 格式的原始消息
     * @return {@code plain} 只保留链接标题；{@code withLinks} 保留 {@code [标题](地址)} 与裸地址
     */
    public static FormattedMessage formatMarkdown(String message) {
        if (message == null || message.isEmpty()) {
            return FormattedMessage.plain("");
        }
        if (!message.contains("](") && !message.contains("http")) {
            String plain = convertEmphasis(message);
            return new FormattedMessage(plain, plain);
        }

        List<LinkRef> links = new ArrayList<>();
        Matcher matcher = LINK_PATTERN.matcher(message);
        StringBuilder protectedText = new StringBuilder(message.length());
        while (matcher.find()) {
            String url = matcher.group(2) != null ? matcher.group(2) : matcher.group(3);
            String title = matcher.group(1) != null ? matcher.group(1) : url;
            links.add(new LinkRef(title, url, matcher.group(1) == null));
            matcher.appendReplacement(protectedText, Matcher.quoteReplacement("\uE000" + (links.size() - 1) + "\uE001"));
        }
        matcher.appendTail(protectedText);

        String emphasized = convertEmphasis(protectedText.toString());
        return new FormattedMessage(restoreLinks(emphasized, links, false), restoreLinks(emphasized, links, true));
    }

    /**
     * 文本里是否有可点击的链接
     */
    public static boolean containsLink(String message) {
        return message != null && LINK_PATTERN.matcher(message).find();
    }

    /**
     * 把保留链接的文本转成聊天栏组件：链接段可点击打开、悬停显示地址，其余文本原样保留颜色码。
     *
     * <p>聊天框里纯文本地址不能点，必须带上 open_url 点击事件才会被客户端当成链接。</p>
     *
     * @param message 带 legacy 颜色码、含 Markdown 链接或裸地址的文本
     * @return 组件数组；没有链接时等价于 {@link TextComponent#fromLegacyText(String)}
     */
    public static BaseComponent[] toChatComponents(String message) {
        String text = message != null ? message : "";
        List<BaseComponent> parts = new ArrayList<>();
        StringBuilder segment = new StringBuilder();
        LegacyFormat format = new LegacyFormat();
        Matcher matcher = LINK_PATTERN.matcher(text);
        int last = 0;
        while (matcher.find()) {
            format.track(text, last, matcher.start());
            segment.append(text, last, matcher.start());
            flushText(parts, segment);
            addLink(parts, matcher.group(1) != null ? matcher.group(1) : matcher.group(3),
                    matcher.group(2) != null ? matcher.group(2) : matcher.group(3), format);
            // 链接组件带着自己的颜色与下划线，之后的文本要回到链接之前的格式
            segment.append(format.restorePrefix());
            last = matcher.end();
        }
        segment.append(text.substring(last));
        flushText(parts, segment);
        return parts.toArray(new BaseComponent[0]);
    }

    private static String convertEmphasis(String message) {
        // 先处理行内代码（避免内部 ** 被错误处理）
        message = MARKDOWN_CODE.matcher(message).replaceAll("§7$1§r");
        // 处理加粗 **text**
        message = MARKDOWN_BOLD.matcher(message).replaceAll("§l$1§r");
        // 处理斜体 *text*
        return MARKDOWN_ITALIC.matcher(message).replaceAll("§o$1§r");
    }

    /**
     * 把占位符换回链接：保留形态还原成 {@code [标题](地址)}，普通形态只留标题
     */
    private static String restoreLinks(String text, List<LinkRef> links, boolean keepLinks) {
        StringBuilder restored = new StringBuilder(text.length() + 32);
        Matcher matcher = LINK_TOKEN.matcher(text);
        while (matcher.find()) {
            LinkRef link = links.get(Integer.parseInt(matcher.group(1)));
            String replacement;
            if (link.bare()) {
                replacement = link.url();
            } else if (keepLinks) {
                replacement = "[" + link.title() + "](" + link.url() + ")";
            } else {
                replacement = convertEmphasis(link.title());
            }
            matcher.appendReplacement(restored, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(restored);
        return restored.toString();
    }

    private static void flushText(List<BaseComponent> parts, StringBuilder segment) {
        if (segment.length() == 0) {
            return;
        }
        Collections.addAll(parts, TextComponent.fromLegacyText(segment.toString()));
        segment.setLength(0);
    }

    private static void addLink(List<BaseComponent> parts, String title, String url, LegacyFormat format) {
        ClickEvent clickEvent = new ClickEvent(ClickEvent.Action.OPEN_URL, url);
        HoverEvent hoverEvent = new HoverEvent(HoverEvent.Action.SHOW_TEXT, new ComponentBuilder(url).create());
        // 沿用链接位置的样式（加粗、斜体等），颜色统一成链接色
        String styled = format.stylePrefix() + convertEmphasis(title);
        for (BaseComponent component : TextComponent.fromLegacyText(styled)) {
            if (component.toPlainText().isEmpty()) {
                continue;
            }
            component.setColor(LINK_COLOR);
            component.setUnderlined(true);
            component.setClickEvent(clickEvent);
            component.setHoverEvent(hoverEvent);
            parts.add(component);
        }
    }

    /**
     * 一条链接；{@code bare} 为真表示来自裸地址，标题即地址本身
     */
    private record LinkRef(String title, String url, boolean bare) {
    }

    /**
     * legacy 颜色码的生效状态，规则与原版一致：颜色码会清掉已有样式，样式码在其后叠加，§r 全部清空
     */
    private static final class LegacyFormat {
        private String color = "";
        private String styles = "";

        /**
         * 记录 {@code text[from, to)} 内的颜色码
         */
        void track(String text, int from, int to) {
            for (int i = from; i + 1 < to; i++) {
                if (text.charAt(i) != COLOR_CHAR) {
                    continue;
                }
                char code = Character.toLowerCase(text.charAt(i + 1));
                String hex = code == 'x' ? hexColor(text, i, to) : null;
                if (hex != null) {
                    setColor(hex);
                    i += hex.length() - 1;
                } else if (code == 'r') {
                    color = "";
                    styles = "";
                    i++;
                } else if (STYLE_CODES.indexOf(code) >= 0) {
                    if (styles.indexOf(code) < 0) {
                        styles += code;
                    }
                    i++;
                } else if (COLOR_CODES.indexOf(code) >= 0) {
                    setColor(String.valueOf(COLOR_CHAR) + code);
                    i++;
                }
            }
        }

        /**
         * 以 §r 开头、带上当前生效样式的前缀，供链接沿用
         */
        String stylePrefix() {
            return COLOR_CHAR + "r" + coded(styles);
        }

        /**
         * 以 §r 开头、能恢复到当前状态的颜色码序列
         */
        String restorePrefix() {
            return COLOR_CHAR + "r" + color + coded(styles);
        }

        private void setColor(String codes) {
            color = codes;
            styles = "";
        }

        /**
         * 给每个样式码字符补上 §
         */
        private static String coded(String codes) {
            StringBuilder sb = new StringBuilder(codes.length() * 2);
            for (int i = 0; i < codes.length(); i++) {
                sb.append(COLOR_CHAR).append(codes.charAt(i));
            }
            return sb.toString();
        }

        /**
         * 读取从 {@code start} 起的十六进制颜色（§x§R§R§G§G§B§B），形状不符时返回 null
         */
        private static String hexColor(String text, int start, int end) {
            if (start + 14 > end) {
                return null;
            }
            for (int i = start + 2; i < start + 14; i += 2) {
                if (text.charAt(i) != COLOR_CHAR || COLOR_CODES.indexOf(Character.toLowerCase(text.charAt(i + 1))) < 0) {
                    return null;
                }
            }
            return text.substring(start, start + 14);
        }
    }
}
