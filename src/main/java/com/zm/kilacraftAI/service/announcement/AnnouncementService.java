package com.zm.kilacraftAI.service.announcement;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.common.util.TextWidthUtil;
import com.zm.kilacraftAI.compat.folia.FoliaCompat;
import com.zm.kilacraftAI.i18n.I18nService;
import com.zm.kilacraftAI.i18n.LanguageProfile;
import com.zm.kilacraftAI.i18n.LanguageRegistry;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

/**
 * 官方公告服务：拉取双仓库静态 announcement.json，服务器级缓存 + 懒加载刷新
 *
 * <p>拉取时机：启动延迟一次 + TTL 过期后由下一次玩家登录触发（maybeRefreshAsync）+
 * 管理员命令强制刷新（forceRefreshAsync）。single-flight（CAS）保证并发触发只发一次
 * HTTP；失败同样计入冷却并保留上次缓存继续服务；无人登录的服务器不发请求。</p>
 *
 * <p>展示出口消费同一份内存快照：AI 登录问候转达（pollForGreeting，注入即标记已读、
 * 每登录最多 1 条）、命令与 Mod 面板（getVisible，全量不标记）、控制台启动横幅
 * （getActiveForConsole，ADMIN/ALL）。</p>
 *
 * @author Zm_Mmm
 * @since 2026-08-16
 */
public class AnnouncementService {

    private static final int CONNECT_TIMEOUT_MS = 5000;
    private static final int READ_TIMEOUT_MS = 10000;
    /**
     * 响应体最大允许字符数（256 KB），防异常响应导致 OOM
     */
    private static final int MAX_RESPONSE_CHARS = 256 * 1024;
    /**
     * 生效公告条数上限：超出部分忽略并告警（每登录最多转达 1 条，20 条已远超展示能力）
     */
    private static final int MAX_ACTIVE_MESSAGES = 20;

    private final KilacraftAI plugin;
    private final String currentVersion;
    private final AnnouncementSeenStore seenStore;

    /**
     * 当前生效公告（不可变快照，volatile 发布）
     */
    private volatile List<AnnouncementMessage> active = List.of();
    /**
     * 最近一次拉取尝试的时间戳（成功与失败都更新，失败计冷却防窗口内反复重试）
     */
    private volatile long lastFetchAt;
    private final AtomicBoolean fetching = new AtomicBoolean(false);

    public AnnouncementService(KilacraftAI plugin) {
        this.plugin = plugin;
        this.currentVersion = plugin.getDescription().getVersion();
        this.seenStore = new AnnouncementSeenStore(plugin.getDataFolder().toPath());
        this.seenStore.load();
    }

    /**
     * TTL 门 + single-flight 刷新：缓存未过期直接返回；过期则异步拉取，调用方不阻塞
     *
     * @return true=本次成功应用了新数据；false=未到期/失败/已在途
     */
    public CompletableFuture<Boolean> maybeRefreshAsync() {
        if (!isEnabled()) {
            return CompletableFuture.completedFuture(false);
        }
        long ttlMs = Math.max(1, plugin.getConfigManager().getAnnouncementFetchIntervalMinutes()) * 60_000L;
        if (System.currentTimeMillis() - lastFetchAt < ttlMs) {
            return CompletableFuture.completedFuture(false);
        }
        return doRefresh();
    }

    /**
     * 管理员命令强制刷新：绕过 TTL，仍受 single-flight 约束
     */
    public CompletableFuture<Boolean> forceRefreshAsync() {
        if (!isEnabled()) {
            return CompletableFuture.completedFuture(false);
        }
        return doRefresh();
    }

    private CompletableFuture<Boolean> doRefresh() {
        if (!fetching.compareAndSet(false, true)) {
            return CompletableFuture.completedFuture(false);
        }
        return CompletableFuture.supplyAsync(() -> {
            try {
                List<AnnouncementMessage> fetched = fetchFromSources();
                if (fetched == null) {
                    PluginLoggerUtil.warn("公告", I18nService.tr("官方公告拉取失败，保留上次缓存"));
                    return false;
                }
                active = fetched;
                seenStore.cleanup(fetched.stream().map(AnnouncementMessage::id).collect(Collectors.toUnmodifiableSet()));
                PluginLoggerUtil.info("公告", I18nService.tr("已刷新官方公告（{} 条生效）"), fetched.size());
                return true;
            } catch (Exception e) {
                PluginLoggerUtil.debug("公告", I18nService.tr("官方公告刷新异常: {}"), e.getMessage());
                return false;
            } finally {
                lastFetchAt = System.currentTimeMillis();
                fetching.set(false);
            }
        }, FoliaCompat.getIOPool());
    }

    /**
     * 问候转达取件：按文件顺序取第一条「受众匹配且未读」的公告，标记已读并落盘后返回。
     * 每登录最多 1 条由「只取一条」天然保证；注入即标记（乐观，问候失败不回滚）。
     *
     * @param adminInfo 接收者是否持有 kilacraft.admin.info（决定 ADMIN 受众可见性）
     */
    public synchronized Optional<AnnouncementMessage> pollForGreeting(UUID playerId, boolean adminInfo) {
        if (!isEnabled() || !plugin.getConfigManager().isAnnouncementPlayerMessagesEnabled()) {
            return Optional.empty();
        }
        for (AnnouncementMessage message : active) {
            if (!visibleTo(message, adminInfo)) {
                continue;
            }
            if (seenStore.hasSeen(playerId, message.id())) {
                continue;
            }
            seenStore.markAndPersist(playerId, message.id());
            return Optional.of(message);
        }
        return Optional.empty();
    }

    /**
     * 当前可见公告全量（命令 / Mod 面板用，不标记已读）
     */
    public List<AnnouncementMessage> getVisible(boolean adminInfo) {
        if (!isEnabled()) {
            return List.of();
        }
        return active.stream().filter(m -> visibleTo(m, adminInfo)).toList();
    }

    /**
     * 控制台启动横幅内容（ADMIN/ALL；控制台观众是服主，PLAYER-only 不上控制台）
     */
    public List<AnnouncementMessage> getActiveForConsole() {
        if (!isEnabled()) {
            return List.of();
        }
        return active.stream().filter(m -> m.audience() != AnnouncementMessage.Audience.PLAYER).toList();
    }

    /**
     * 控制台框线横幅（样式对齐版本更新提示框：自适应宽度、全角字符按 2 列计）
     */
    public void printConsoleBanner() {
        List<AnnouncementMessage> messages = getActiveForConsole();
        if (messages.isEmpty()) {
            return;
        }

        String yellow = ChatColor.YELLOW.toString();
        String gold = ChatColor.GOLD.toString();
        String white = ChatColor.WHITE.toString();
        String aqua = ChatColor.AQUA.toString();
        String underline = ChatColor.UNDERLINE.toString();
        String reset = ChatColor.RESET.toString();

        List<Row> rows = new ArrayList<>();
        rows.add(new Row(gold + I18nService.tr("官方公告") + reset + yellow + " / " + reset + gold + "Official Announcement" + reset));
        for (AnnouncementMessage message : messages) {
            if (rows.size() > 1) {
                rows.add(new Row(""));
            }
            rows.add(new Row(white + message.text() + reset));
            if (message.url() != null && !message.url().isEmpty()) {
                rows.add(new Row(aqua + underline + message.url() + reset));
            }
        }
        int inner = rows.stream().mapToInt(Row::width).max().orElse(0);
        String dashes = "═".repeat(inner + 4);
        Bukkit.getConsoleSender().sendMessage(yellow + "╔" + dashes + "╗");
        for (Row row : rows) {
            Bukkit.getConsoleSender().sendMessage(yellow + "║" + reset + "  " + row.colored() + " ".repeat(Math.max(0, inner - row.width() + 2)) + yellow + "║");
        }
        Bukkit.getConsoleSender().sendMessage(yellow + "╚" + dashes + "╝");
    }

    private boolean isEnabled() {
        return plugin.getConfigManager().isAnnouncementEnabled();
    }

    private static boolean visibleTo(AnnouncementMessage message, boolean adminInfo) {
        return message.audience() == AnnouncementMessage.Audience.ALL || message.audience() == AnnouncementMessage.Audience.PLAYER || (adminInfo && message.audience() == AnnouncementMessage.Audience.ADMIN);
    }

    /**
     * 主备源顺序拉取；两端点均为固定域名 https，不跟随重定向
     *
     * @return 解析后的生效公告；两端都失败或解析失败返回 null（保留 last-good）
     */
    List<AnnouncementMessage> fetchFromSources() {
        Source primary = LanguageRegistry.current().preferredUpdateSource() == LanguageProfile.UpdateSource.GITEE ? Source.GITEE : Source.GITHUB;
        Source secondary = primary == Source.GITEE ? Source.GITHUB : Source.GITEE;
        String body = fetchBody(primary);
        if (body == null) {
            body = fetchBody(secondary);
        }
        if (body == null) {
            return null;
        }
        return parse(body);
    }

    /**
     * 同步请求发布源。阻塞网络调用，调用方须在 IO 线程池中执行。
     *
     * <p>Gitee 的 raw 直链固定 302 到 raw.giteeusercontent.com 的签名 URL，因此受控跟随
     * 重定向：仅允许白名单域（初始域 + Gitee raw CDN），至多一跳，其余一律拒绝。</p>
     *
     * @return 响应体文本；请求失败、重定向越权、非 200、超限时返回 null
     */
    String fetchBody(Source source) {
        String url = source.url;
        for (int hop = 0; hop < 2; hop++) {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setRequestMethod("GET");
                conn.setRequestProperty("User-Agent", "Kilacraft-AI/" + currentVersion);
                conn.setRequestProperty("Accept", "application/json");
                conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
                conn.setReadTimeout(READ_TIMEOUT_MS);
                conn.setInstanceFollowRedirects(false);
                int code = conn.getResponseCode();
                if (code == HttpURLConnection.HTTP_MOVED_PERM || code == HttpURLConnection.HTTP_MOVED_TEMP || code == HttpURLConnection.HTTP_SEE_OTHER || code == 307 || code == 308) {
                    String location = conn.getHeaderField("Location");
                    if (location == null) {
                        return null;
                    }
                    URL next = new URL(new URL(url), location);
                    if (!isAllowedHost(next.getHost())) {
                        PluginLoggerUtil.debug("公告", I18nService.tr("公告源重定向到非白名单域: {}"), next.getHost());
                        return null;
                    }
                    url = next.toString();
                    continue;
                }
                if (code != 200) {
                    return null;
                }
                return readResponseBody(conn);
            } catch (Exception e) {
                return null;
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
            }
        }
        return null;
    }

    private static boolean isAllowedHost(String host) {
        return "gitee.com".equals(host) || "raw.giteeusercontent.com".equals(host) || "raw.githubusercontent.com".equals(host);
    }

    /**
     * 读取响应体，超过 MAX_RESPONSE_CHARS 返回 null
     */
    private String readResponseBody(HttpURLConnection conn) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            int totalChars = 0;
            while ((line = reader.readLine()) != null) {
                totalChars += line.length();
                if (totalChars > MAX_RESPONSE_CHARS) {
                    return null;
                }
                sb.append(line);
            }
        }
        return sb.toString();
    }

    /**
     * 严格解析并按 expire 过滤：必填字段缺失/受众非法/日期不可解析的条目跳过，
     * 非 https 的 url 丢弃链接保留文本，已过期条目留档不进缓存。
     *
     * @return 生效公告（至多 {@link #MAX_ACTIVE_MESSAGES} 条）；整体不是 JSON 数组时返回 null
     */
    static List<AnnouncementMessage> parse(String body) {
        JsonArray array;
        try {
            array = JsonParser.parseString(body).getAsJsonArray();
        } catch (Exception e) {
            return null;
        }
        LocalDate today = LocalDate.now();
        List<AnnouncementMessage> result = new ArrayList<>();
        for (JsonElement element : array) {
            if (!element.isJsonObject()) {
                continue;
            }
            JsonObject obj = element.getAsJsonObject();
            String id = readString(obj, "id");
            String text = readString(obj, "text");
            String audienceStr = readString(obj, "audience");
            String url = readString(obj, "url");
            String expireStr = readString(obj, "expire");
            if (id.isEmpty() || text.isEmpty() || expireStr.isEmpty()) {
                continue;
            }
            AnnouncementMessage.Audience audience;
            try {
                audience = AnnouncementMessage.Audience.valueOf(audienceStr);
            } catch (IllegalArgumentException e) {
                continue;
            }
            LocalDate expire;
            try {
                expire = LocalDate.parse(expireStr);
            } catch (Exception e) {
                continue;
            }
            if (expire.isBefore(today)) {
                continue;
            }
            if (url != null && !url.startsWith("https://")) {
                url = null;
            }
            result.add(new AnnouncementMessage(id, audience, text, url, expire));
        }
        if (result.size() > MAX_ACTIVE_MESSAGES) {
            PluginLoggerUtil.warn("公告", I18nService.tr("生效公告超过 {} 条，超出部分已忽略"), MAX_ACTIVE_MESSAGES);
            result = new ArrayList<>(result.subList(0, MAX_ACTIVE_MESSAGES));
        }
        return List.copyOf(result);
    }

    private static String readString(JsonObject obj, String field) {
        return obj.has(field) && !obj.get(field).isJsonNull() ? obj.get(field).getAsString() : "";
    }

    /**
     * 横幅行：带色文本 + 去色可见宽度（全角 2 列、半角 1 列）
     */
    private record Row(String colored) {
        int width() {
            return TextWidthUtil.displayWidth(colored.replaceAll("§.", ""));
        }
    }

    /**
     * 发布源：按语言选择主源，兼顾国内外网络可达性；主源失败回退备源
     */
    enum Source {
        GITEE("https://gitee.com/zm_mmm/kilacraft-ai/raw/master/announcement.json"), GITHUB("https://raw.githubusercontent.com/axy-yxa/Kilacraft-AI/master/announcement.json");

        final String url;

        Source(String url) {
            this.url = url;
        }
    }
}
