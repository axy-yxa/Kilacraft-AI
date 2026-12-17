package com.zm.kilacraftAI.llm;

import com.zm.kilacraftAI.common.util.PluginLoggerUtil;
import com.zm.kilacraftAI.i18n.I18nService;

import java.util.Locale;

/**
 * 统一处理通用 LLM 配置中的历史兼容值。
 *
 * <p>仅在内存中规范化模型名称和 OpenAI Chat Completions API 地址，不修改用户配置文件。</p>
 *
 * @author Zm_Mmm
 * @since 2026-07-31
 */
public final class LLMCompatibilityResolver {

    private static final String CHAT_COMPLETIONS_SUFFIX = "/chat/completions";

    /**
     * 本插件使用的接口协议：OpenAI Chat Completions。
     *
     * <p>其他主流协议（Anthropic Messages、OpenAI Responses、Gemini generateContent）的请求体、认证头、
     * 流式格式都不同，目前不支持；但这些厂商都另提供 Chat Completions 兼容端点，地址填对即可使用。</p>
     */
    public enum ApiProtocol {
        /** OpenAI Chat Completions（含各厂商的兼容端点） */
        CHAT_COMPLETIONS,
        /** Anthropic Messages：{@code /v1/messages} */
        ANTHROPIC_MESSAGES,
        /** OpenAI Responses：{@code /v1/responses} */
        OPENAI_RESPONSES,
        /** Gemini：{@code /models/{model}:generateContent} 或 {@code :streamGenerateContent} */
        GEMINI_GENERATE_CONTENT,
        /** 认不出的地址：按 Chat Completions 补全 */
        UNKNOWN
    }

    /**
     * 地址解析结果：补全后的地址 + 识别出的协议 + 是否需要提示服主。
     */
    public record ResolvedApiUrl(String url, ApiProtocol protocol) {

        /**
         * 该地址能否用本插件的 Chat Completions 通道请求。
         */
        public boolean isSupported() {
            return protocol == ApiProtocol.CHAT_COMPLETIONS || protocol == ApiProtocol.UNKNOWN;
        }
    }

    private LLMCompatibilityResolver() {
    }

    /**
     * 将已废弃的 DeepSeek 模型名映射到官方现行规范名。
     *
     * <p>官方模型名经历两轮更名：V4 发布时 {@code deepseek-chat}/{@code deepseek-reasoner} 停用；
     * V4.1-Flash 发布后 {@code deepseek-flash} 成为 Flash 线的规范名，
     * {@code deepseek-v4-flash} 与 {@code deepseek-v4-flash-vision-exp} 退役（官方暂时仍接受，
     * 自动路由到 V4.1 Flash）。这里统一改写到现行规范名，不再依赖已退役的别名；
     * 官方接口对模型名区分大小写（{@code DeepSeek-Flash} 会被拒绝），所以规范名本身也走这里，
     * 大小写与首尾空白一律归一。仅内存改写，不修改配置文件。</p>
     *
     * @param model 配置中的模型名
     * @return 兼容后的模型名
     */
    public static String resolveModel(String model) {
        if (model == null) {
            return null;
        }

        String normalized = model.trim();
        return switch (normalized.toLowerCase(Locale.ROOT)) {
            case "deepseek-chat", "deepseek-v4-flash", "deepseek-v4-flash-vision-exp", "deepseek-flash" -> "deepseek-flash";
            case "deepseek-reasoner", "deepseek-v4-pro" -> "deepseek-v4-pro";
            default -> normalized;
        };
    }

    /**
     * 将 API 地址解析为 Chat Completions 端点，并识别它指向的协议。
     *
     * <p>只填到版本号（如 {@code https://api.deepseek.com/v1}）或带尾斜杠的地址会补上 {@code /chat/completions}；
     * 已经是 Chat Completions 端点的不变。指向其他协议的地址（Anthropic Messages、OpenAI Responses、Gemini）
     * **原样保留、不追加**——此前会把它补成 {@code /v1/messages/chat/completions} 这样的坏地址，请求失败却看不出原因；
     * 现在通过 {@link ResolvedApiUrl#protocol()} 让调用方能给出明确提示。查询串与片段不受影响。</p>
     *
     * @param apiUrl 配置中的 API 地址
     * @return 解析结果；入参为 null 时返回 null
     */
    public static ResolvedApiUrl resolveApiUrlDetailed(String apiUrl) {
        if (apiUrl == null) {
            return null;
        }

        String value = apiUrl.trim();
        if (value.isEmpty()) {
            return new ResolvedApiUrl(value, ApiProtocol.UNKNOWN);
        }
        int suffixStart = firstQueryOrFragmentIndex(value);
        String endpoint = suffixStart >= 0 ? value.substring(0, suffixStart) : value;
        String suffix = suffixStart >= 0 ? value.substring(suffixStart) : "";

        endpoint = trimTrailingSlashes(endpoint);
        String lowerEndpoint = endpoint.toLowerCase(Locale.ROOT);

        // 其他协议：识别后原样保留，不做任何补全
        if (lowerEndpoint.endsWith("/messages")) {
            return new ResolvedApiUrl(endpoint + suffix, ApiProtocol.ANTHROPIC_MESSAGES);
        }
        if (lowerEndpoint.endsWith("/responses")) {
            return new ResolvedApiUrl(endpoint + suffix, ApiProtocol.OPENAI_RESPONSES);
        }
        if (lowerEndpoint.endsWith(":generatecontent") || lowerEndpoint.endsWith(":streamgeneratecontent")) {
            return new ResolvedApiUrl(endpoint + suffix, ApiProtocol.GEMINI_GENERATE_CONTENT);
        }

        // Chat Completions：已是端点或可安全补全
        if (lowerEndpoint.endsWith(CHAT_COMPLETIONS_SUFFIX)) {
            return new ResolvedApiUrl(endpoint + suffix, ApiProtocol.CHAT_COMPLETIONS);
        }
        if (lowerEndpoint.endsWith("/chat")) {
            return new ResolvedApiUrl(endpoint + "/completions" + suffix, ApiProtocol.CHAT_COMPLETIONS);
        }
        return new ResolvedApiUrl(endpoint + CHAT_COMPLETIONS_SUFFIX + suffix, ApiProtocol.UNKNOWN);
    }

    /**
     * 将 API 地址补全为 Chat Completions 端点。只需要地址、不关心协议时的便捷方法。
     *
     * @param apiUrl 配置中的 API 地址
     * @return 兼容后的 API 地址
     */
    public static String resolveApiUrl(String apiUrl) {
        ResolvedApiUrl resolved = resolveApiUrlDetailed(apiUrl);
        return resolved != null ? resolved.url() : null;
    }

    /**
     * 地址指向本插件不支持的协议时，提示服主改用该厂商的 Chat Completions 兼容端点。
     *
     * <p>只在配置加载时调用，每次加载最多一条提示。</p>
     *
     * @param configName 配置段名（如 {@code llm}、{@code thinking_model}），用于定位是哪一项
     * @param resolved   解析结果
     */
    public static void warnIfUnsupportedProtocol(String configName, ResolvedApiUrl resolved) {
        if (resolved == null || resolved.isSupported()) {
            return;
        }
        String hint = switch (resolved.protocol()) {
            case ANTHROPIC_MESSAGES -> I18nService.tr("{}：api_url 指向 Anthropic Messages 接口（{}），本插件只支持 Chat Completions。Claude 请改填 https://api.anthropic.com/v1/ 或 https://api.anthropic.com/v1/chat/completions", configName, resolved.url());
            case OPENAI_RESPONSES -> I18nService.tr("{}：api_url 指向 OpenAI Responses 接口（{}），本插件只支持 Chat Completions。请改填 https://api.openai.com/v1/chat/completions", configName, resolved.url());
            case GEMINI_GENERATE_CONTENT -> I18nService.tr("{}：api_url 指向 Gemini 原生接口（{}），本插件只支持 Chat Completions。Gemini 请改填 https://generativelanguage.googleapis.com/v1beta/openai/chat/completions", configName, resolved.url());
            default -> I18nService.tr("{}：api_url（{}）指向本插件不支持的接口，本插件只支持 Chat Completions", configName, resolved.url());
        };
        PluginLoggerUtil.warn("LLM 配置", hint);
    }

    private static int firstQueryOrFragmentIndex(String value) {
        int queryIndex = value.indexOf('?');
        int fragmentIndex = value.indexOf('#');
        if (queryIndex < 0) {
            return fragmentIndex;
        }
        if (fragmentIndex < 0) {
            return queryIndex;
        }
        return Math.min(queryIndex, fragmentIndex);
    }

    private static String trimTrailingSlashes(String value) {
        int end = value.length();
        while (end > 0 && value.charAt(end - 1) == '/') {
            end--;
        }
        return value.substring(0, end);
    }

}
