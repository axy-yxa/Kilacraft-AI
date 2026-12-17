package com.zm.kilacraftAI.skills.webfetch;

import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.common.enums.PluginPermissionEnum;
import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.compat.folia.FoliaCompat;
import com.zm.kilacraftAI.config.SkillConfigManager;
import com.zm.kilacraftAI.config.WebConfigManager;
import com.zm.kilacraftAI.i18n.I18nService;
import com.zm.kilacraftAI.llm.ThinkingModelCapable;
import com.zm.kilacraftAI.skills.framework.*;
import okhttp3.*;
import okio.BufferedSource;
import org.bukkit.entity.Player;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.safety.Safelist;

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * 网页抓取技能：抓取指定 URL 的网页内容，提取正文后供 LLM 总结。
 *
 * <p>零配置——纯本地 OkHttp+Jsoup 实现，无需任何 API Key。内建 SSRF 防护：
 * 协议白名单（强制 HTTPS）+ 自定义 {@link Dns} 把 IP 内网检查内嵌进 DNS 解析，
 * 消除「检查 IP 与实际连接」两次独立 DNS 之间的 TOCTOU（DNS rebinding）窗口。
 * 响应体按字节硬上限读取，防止超大页面导致 OOM。</p>
 *
 * <p>一次最多抓 3 个地址，并发执行；抓取成功的页面在 {@link FetchedPageCache} 里
 * 短时缓存，追问同一页面时不再重新抓取。</p>
 *
 * @author Zm_Mmm
 * @since 2026-07-24
 */
public class WebFetchSkill implements Skill {

    private static final String SKILL_NAME = "web_fetch";
    private static final String LOG_PREFIX = "网页抓取";
    /**
     * 一次请求最多抓取的地址数：再多会成倍放大对外请求量与等待时间
     */
    private static final int MAX_URLS = 3;
    /**
     * 多地址时单个地址正文上限的下限，保证每页都还读得到内容
     */
    private static final int MIN_CHARS_PER_URL = 1500;
    /**
     * 地址末尾这些标点属于句子而不属于地址
     */
    private static final String TRAILING_PUNCTUATION = ".,;:!?，；。：！？";
    /**
     * 静态持有：/kila reload 重建技能实例后缓存仍然可用
     */
    private static final FetchedPageCache PAGE_CACHE = new FetchedPageCache(System::currentTimeMillis);

    private final SkillConfigManager configManager;

    /**
     * SSRF 防护 DNS：把内网/回环/链路本地地址拒绝内嵌进 OkHttp 的 DNS 解析环节。
     *
     * <p>关键不变量——OkHttp 实际连接的 IP 就是此处校验通过的 IP，不存在「校验一次、
     * 连接另一次」的两次独立 DNS 解析，从根上消除 DNS rebinding（TTL=0 攻击者中途
     * 把域名解析切到内网）的 TOCTOU 窗口。校验失败的地址以 {@link UnknownHostException}
     * 抛出，OkHttp 不会尝试连接。</p>
     */
    private static final Dns SSRF_GUARD_DNS = hostname -> {
        List<InetAddress> addresses = Dns.SYSTEM.lookup(hostname);
        for (InetAddress addr : addresses) {
            if (addr.isLoopbackAddress() || addr.isSiteLocalAddress() || addr.isLinkLocalAddress() || addr.isAnyLocalAddress() || addr.isMulticastAddress()) {
                throw new UnknownHostException(I18nService.tr("SSRF 防护：拒绝访问内网地址 {}", addr.getHostAddress()));
            }
        }
        return addresses;
    };

    public WebFetchSkill() {
        this.configManager = SkillConfigManager.getInstance();
        if (configManager != null && configManager.getSkillConfig(this) == null) {
            configManager.saveDefaultSkillConfig(this);
            configManager.loadSingleSkillConfig(this);
        }
    }

    private SkillConfig getConfig() {
        return configManager != null ? configManager.getSkillConfig(this) : null;
    }

    @Override
    public String getName() {
        return SKILL_NAME;
    }

    @Override
    public String getDescription() {
        SkillConfig config = getConfig();
        return config != null ? config.getDescription() : "";
    }

    @Override
    public Map<String, String> getActions() {
        SkillConfig config = getConfig();
        return (config != null && config.getActionDescriptions() != null) ? new LinkedHashMap<>(config.getActionDescriptions()) : Collections.emptyMap();
    }

    @Override
    public List<String> getHints() {
        SkillConfig config = getConfig();
        return config != null ? config.getHints() : List.of();
    }

    @Override
    public String getRequiredPermission() {
        return PluginPermissionEnum.WEB_FETCH.getNode();
    }

    @Override
    public boolean isAvailable(SkillContext context) {
        WebConfigManager cm = KilacraftAI.getInstance().getWebConfigManager();
        return cm != null && cm.isFetchEnabled();
    }

    @Override
    public CompletableFuture<SkillResult> execute(SkillContext context) {
        // 权限校验：player 为 null 视为无权限（正常调用路径必有在线 player）
        Player player = context.getPlayer();
        if (player == null || !PluginPermissionEnum.WEB_FETCH.hasPermission(player)) {
            return CompletableFuture.completedFuture(SkillResult.failure(I18nService.tr("你没有权限使用此功能: {}", PluginPermissionEnum.WEB_FETCH.getNode())));
        }

        String action = context.getAction();
        if (!"fetch".equals(action)) {
            return CompletableFuture.completedFuture(SkillResult.failure(I18nService.tr("未知动作: {}", action)));
        }

        WebConfigManager cm = KilacraftAI.getInstance().getWebConfigManager();
        if (cm == null) {
            return CompletableFuture.completedFuture(SkillResult.failure(I18nService.tr("Web 抓取配置未初始化")));
        }

        String url = SkillEntityHelper.getString(context, "url");
        if (url == null || url.isBlank()) {
            return CompletableFuture.completedFuture(SkillResult.needInfo(I18nService.tr("请提供你想查看的网页链接")));
        }

        String question = SkillEntityHelper.getString(context, "question");
        if (question == null || question.isBlank()) {
            question = "";
        }
        final String finalQuestion = question;

        int timeout = cm.getFetchTimeoutSeconds();
        final boolean ssrfEnabled = cm.isFetchSsrfProtection();
        List<String> urls = splitUrls(url);
        if (urls.isEmpty()) {
            // 只给了裸域名之类：沿用协议校验给出的原因，玩家得到明确提示而不是「请提供链接」
            String reason = checkScheme(url.trim(), ssrfEnabled);
            return CompletableFuture.completedFuture(SkillResult.failure(reason != null ? reason : I18nService.tr("请提供你想查看的网页链接")));
        }
        // 多地址时每个地址的正文上限相应降低，喂给 LLM 的总量与单页相当
        int maxTextChars = cm.getFetchMaxTextChars();
        int charsPerUrl = urls.size() == 1 ? maxTextChars : Math.max(MIN_CHARS_PER_URL, maxTextChars / urls.size());

        // SSRF 防护与抓取均走异步——checkScheme 中的 DNS 解析是阻塞 IO，不能在 execute
        // 同步路径执行（execute 由 SkillManager 同步调用，调用栈可能在主线程/区域线程）。
        // 异步抓取，skill 自管超时（框架不施加 execute 超时）
        return fetchAll(urls, cm, timeout, ssrfEnabled, charsPerUrl)
                .thenApply(results -> assemble(urls, results, finalQuestion))
                .exceptionally(e -> SkillResult.failure(I18nService.tr("网页抓取超时: {}", String.join(", ", urls)), e));
    }

    /**
     * 从 url 参数里拆出地址：按空白、中文逗号、中文分号切分，只认 http(s)，按出现顺序去重。
     * 不按英文逗号切——地址的查询串里可能带逗号。
     *
     * @return 最多 {@value #MAX_URLS} 个地址；一个都没有时为空列表
     */
    static List<String> splitUrls(String raw) {
        LinkedHashSet<String> urls = new LinkedHashSet<>();
        for (String piece : raw.split("[\\s，；]+")) {
            String candidate = stripTrailingPunctuation(piece.trim());
            if (candidate.regionMatches(true, 0, "http://", 0, 7) || candidate.regionMatches(true, 0, "https://", 0, 8)) {
                urls.add(candidate);
                if (urls.size() == MAX_URLS) {
                    break;
                }
            }
        }
        return new ArrayList<>(urls);
    }

    /**
     * 去掉地址末尾的标点：「https://a.example/x, https://b.example/y」这类用逗号加空格分隔的写法里，
     * 逗号会粘在前一个地址上
     */
    private static String stripTrailingPunctuation(String url) {
        int end = url.length();
        while (end > 0 && TRAILING_PUNCTUATION.indexOf(url.charAt(end - 1)) >= 0) {
            end--;
        }
        return url.substring(0, end);
    }

    /**
     * 逐个地址抓取（并发），每个地址先查缓存。单个地址的失败收进结果，不让整体失败
     */
    private static CompletableFuture<List<FetchResult>> fetchAll(List<String> urls, WebConfigManager cm, int timeoutSeconds, boolean ssrfEnabled, int maxTextChars) {
        List<CompletableFuture<FetchResult>> futures = new ArrayList<>(urls.size());
        for (String url : urls) {
            FetchedPageCache.Key cacheKey = new FetchedPageCache.Key(ssrfEnabled, normalizeScheme(url, ssrfEnabled));
            FetchedPageCache.Page cached = PAGE_CACHE.get(cacheKey, maxTextChars);
            if (cached != null) {
                PluginLoggerUtil.debug(LOG_PREFIX, I18nService.tr("命中页面缓存: {}", url));
                futures.add(CompletableFuture.completedFuture(new FetchResult(cached.title(), cached.content())));
                continue;
            }
            futures.add(CompletableFuture.supplyAsync(() -> {
                try {
                    FetchResult result = doFetch(url, cm, timeoutSeconds, ssrfEnabled, maxTextChars);
                    if (result.title() != null) {
                        PAGE_CACHE.put(cacheKey, new FetchedPageCache.Page(result.title(), result.content()), maxTextChars);
                    }
                    return result;
                } catch (Exception e) {
                    // EOFException 之类没有 message，回退为异常类名，避免日志与提示里出现 null
                    String detail = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                    PluginLoggerUtil.error(LOG_PREFIX, I18nService.tr("网页抓取异常: {}", detail), e);
                    return new FetchResult(null, I18nService.tr("网页抓取失败: {}", detail));
                }
            }, FoliaCompat.getIOPool()));
        }
        return CompletableFuture.allOf(futures.toArray(new CompletableFuture[0]))
                .thenApply(ignored -> futures.stream().map(CompletableFuture::join).toList())
                .orTimeout(timeoutSeconds, TimeUnit.SECONDS);
    }

    /**
     * 把各地址的抓取结果组装成技能结果。
     *
     * <p>单个地址：首行是标题（或问题）与正文。多个地址：正文按序编号，只要有一个成功就算成功，
     * 失败的地址连同原因列在末尾；全部失败才返回失败。</p>
     *
     * @param results 与 {@code urls} 一一对应的抓取结果，{@code title} 为 null 表示该地址失败
     */
    static SkillResult assemble(List<String> urls, List<FetchResult> results, String question) {
        if (urls.size() == 1) {
            FetchResult only = results.get(0);
            return only.title() == null ? SkillResult.failure(only.content()) : buildResult(only.title(), only.content(), urls.get(0), question);
        }

        List<String> blocks = new ArrayList<>();
        List<String> failureLines = new ArrayList<>();
        List<Map<String, String>> succeeded = new ArrayList<>();
        List<Map<String, String>> failed = new ArrayList<>();
        String firstUrl = null;
        FetchResult firstPage = null;
        for (int i = 0; i < urls.size(); i++) {
            String url = urls.get(i);
            FetchResult result = results.get(i);
            if (result.title() == null) {
                failureLines.add(I18nService.tr("{}：{}", url, result.content()));
                failed.add(orderedMap("url", url, "reason", result.content()));
                continue;
            }
            if (firstPage == null) {
                firstUrl = url;
                firstPage = result;
            }
            succeeded.add(orderedMap("url", url, "title", result.title(), "content", result.content()));
            blocks.add("[" + succeeded.size() + "] " + (result.title().isEmpty() ? url : result.title()) + "\n---\n" + result.content());
        }
        if (firstPage == null) {
            return SkillResult.failure(String.join("\n", failureLines));
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("url", firstUrl);
        data.put("title", firstPage.title());
        data.put("content", firstPage.content());
        if (!question.isEmpty()) {
            data.put("question", question);
        }
        data.put("results", succeeded);
        if (!failed.isEmpty()) {
            data.put("failed", failed);
        }

        StringBuilder msg = new StringBuilder(I18nService.tr("已抓取 {} 个网页：", succeeded.size()));
        if (!question.isEmpty()) {
            msg.append("\n").append(I18nService.tr("问题: {}", question));
        }
        msg.append("\n").append(String.join("\n\n", blocks));
        if (!failed.isEmpty()) {
            msg.append("\n\n").append(I18nService.tr("以下地址抓取失败："));
            for (String line : failureLines) {
                msg.append("\n- ").append(line);
            }
        }
        return SkillResult.success(msg.toString(), data);
    }

    private static Map<String, String> orderedMap(String... pairs) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            map.put(pairs[i], pairs[i + 1]);
        }
        return map;
    }

    private static SkillResult buildResult(String title, String content, String url, String question) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("url", url);
        data.put("title", title);
        data.put("content", content);
        if (!question.isEmpty()) {
            data.put("question", question);
        }

        StringBuilder msg = new StringBuilder();
        msg.append(I18nService.tr("已抓取网页: {}", title.isEmpty() ? url : title));
        if (!question.isEmpty()) {
            msg.append("\n").append(I18nService.tr("问题: {}", question));
        }
        if (content != null && !content.isEmpty()) {
            msg.append("\n---\n").append(content);
        }
        return SkillResult.success(msg.toString(), data);
    }

    /**
     * @param maxTextChars 正文截断上限（字符数），多地址时由调用方按地址数分摊
     */
    private static FetchResult doFetch(String url, WebConfigManager cm, int timeoutSeconds, boolean ssrfEnabled, int maxTextChars) throws Exception {
        OkHttpClient client = getHttpClient();
        if (client == null) {
            return new FetchResult(null, I18nService.tr("HTTP 客户端不可用"));
        }
        // derived client：注入超时 + 禁用自动重定向（手动逐跳处理，每跳重做 SSRF 校验）；
        // 开启 SSRF 时把 IP 检查内嵌进 DNS 解析，消除 DNS rebinding 的 TOCTOU 窗口。
        OkHttpClient.Builder builder = client.newBuilder().readTimeout(timeoutSeconds, TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false);
        if (ssrfEnabled) {
            builder.dns(SSRF_GUARD_DNS);
        }
        OkHttpClient timedClient = builder.build();

        long maxBodyBytes = (long) cm.getFetchMaxBodySizeMb() * 1024 * 1024;
        String currentUrl = normalizeScheme(url, ssrfEnabled);
        int maxRedirects = 3;
        for (int redirect = 0; redirect <= maxRedirects; redirect++) {
            // 每跳协议白名单校验（DNS 层 IP 检查由 OkHttp 在连接时统一做，无需在此重复）
            String schemeErr = checkScheme(currentUrl, ssrfEnabled);
            if (schemeErr != null) {
                return new FetchResult(null, schemeErr);
            }

            Request request = new Request.Builder().url(currentUrl).header("User-Agent", "Kilacraft-AI/" + KilacraftAI.getInstance().getDescription().getVersion()).header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8").header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8").get().build();

            try (Response response = timedClient.newCall(request).execute()) {
                if (response.isRedirect()) {
                    String location = response.header("Location");
                    if (location == null || location.isBlank()) {
                        return new FetchResult(null, I18nService.tr("网页抓取失败：重定向缺少 Location 头"));
                    }
                    currentUrl = normalizeScheme(resolveRedirectUrl(currentUrl, location), ssrfEnabled);
                    if (redirect >= maxRedirects) {
                        return new FetchResult(null, I18nService.tr("网页抓取失败：重定向次数过多"));
                    }
                    continue;
                }

                if (!response.isSuccessful()) {
                    return new FetchResult(null, I18nService.tr("网页抓取失败，HTTP {}", response.code()));
                }

                String body = readBodyWithLimit(response, maxBodyBytes);

                Document doc = Jsoup.parse(body);
                doc.select("script, style, nav, footer, header, aside, noscript, iframe").remove();
                doc.title();
                String title = doc.title().trim();
                String text = Jsoup.clean(doc.body().html(), Safelist.none());
                if (text.isBlank()) {
                    text = doc.body().text();
                }

                int maxChars = maxTextChars;
                if (text.length() > maxChars) {
                    PluginLoggerUtil.info(LOG_PREFIX, I18nService.tr("网页内容过大（{} 字符），已截取前 {} 字符", text.length(), maxChars));
                    text = text.substring(0, maxChars);
                }

                return new FetchResult(title, text);
            }
        }
        return new FetchResult(null, I18nService.tr("网页抓取失败：重定向次数过多"));
    }

    /**
     * 字节级读取响应体，峰值内存受 maxBytes 严格限制，防止超大响应导致 OOM。
     *
     * <p>上限是「最多读多少」：响应体不足时完整返回；超过时只读入 maxBytes+1 字节用于判定超限，
     * 截断到 maxBytes 后仍按现有「截断后解析」语义处理（不返回失败）。</p>
     */
    static String readBodyWithLimit(Response response, long maxBytes) throws Exception {
        ResponseBody body = response.body();
        if (body == null) {
            return "";
        }
        Charset charset = body.contentType() != null && body.contentType().charset() != null ? body.contentType().charset() : StandardCharsets.UTF_8;
        try (BufferedSource source = body.source()) {
            // request 不足时读到流结束即返回 false；readByteArray(n) 要求恰好 n 字节，否则抛 EOFException
            boolean overLimit = source.request(maxBytes + 1);
            if (overLimit) {
                PluginLoggerUtil.info(LOG_PREFIX, I18nService.tr("响应体超过 {} 字节上限，已截断", maxBytes));
            }
            return source.getBuffer().readString(Math.min(source.getBuffer().size(), maxBytes), charset);
        }
    }

    /**
     * 解析重定向 Location（处理相对路径）
     */
    private static String resolveRedirectUrl(String baseUrl, String location) throws URISyntaxException {
        URI base = new URI(baseUrl);
        URI resolved = base.resolve(location);
        return resolved.toString();
    }

    /**
     * 强制 HTTPS：明文 HTTP 抓取存在降级/中间人注入风险，统一升级到 HTTPS。
     * SSRF 关闭时不升级（兼容内网 http 调试场景，由服主自担风险）。
     */
    private static String normalizeScheme(String url, boolean ssrfEnabled) {
        if (!ssrfEnabled) {
            return url;
        }
        if (url.regionMatches(true, 0, "http://", 0, 7)) {
            return "https://" + url.substring(7);
        }
        return url;
    }

    /**
     * 协议白名单校验（无 IO，可在任意路径调用）。内网 IP 检查由 {@link #SSRF_GUARD_DNS}
     * 在 OkHttp 连接时统一完成，无需在此重复 DNS 解析——避免「校验一次、连接另一次」
     * 的两次独立 DNS 解析导致的 DNS rebinding TOCTOU。
     *
     * @return null 表示协议通过，非 null 表示拒绝原因
     */
    private static String checkScheme(String url, boolean ssrfEnabled) {
        try {
            URI uri = new URI(url);
            String scheme = uri.getScheme();
            if (scheme == null) {
                return I18nService.tr("SSRF 防护：URL 缺少协议 {}", url);
            }
            if (ssrfEnabled) {
                // 强制 HTTPS 后只允许 https
                if (!scheme.equalsIgnoreCase("https")) {
                    return I18nService.tr("SSRF 防护：拒绝非 HTTPS 协议 {}", scheme);
                }
            } else {
                if (!scheme.equalsIgnoreCase("http") && !scheme.equalsIgnoreCase("https")) {
                    return I18nService.tr("SSRF 防护：拒绝非 HTTP(S) 协议 {}", scheme);
                }
            }
            String host = uri.getHost();
            if (host == null || host.isEmpty()) {
                return I18nService.tr("SSRF 防护：URL 缺少主机名 {}", url);
            }
            return null;
        } catch (Exception e) {
            return I18nService.tr("SSRF 防护：拒绝访问 {}", url);
        }
    }

    private static OkHttpClient getHttpClient() {
        if (KilacraftAI.getInstance().getLlmManager() != null && KilacraftAI.getInstance().getLlmManager().getCurrentProvider() instanceof ThinkingModelCapable capable) {
            return capable.getSharedHttpClient();
        }
        return null;
    }

    /**
     * 一次抓取的结局：{@code title} 为 null 表示失败，{@code content} 是原因
     */
    record FetchResult(String title, String content) {
    }
}
