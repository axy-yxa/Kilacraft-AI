package com.zm.kilacraftAI.service.websearch.provider;

import com.google.gson.JsonObject;
import com.zm.kilacraftAI.KilacraftAI;
import com.zm.kilacraftAI.config.WebConfigManager;
import com.zm.kilacraftAI.service.websearch.AbstractSearchProvider;
import com.zm.kilacraftAI.service.websearch.SearchResult;
import okhttp3.Request;
import okhttp3.RequestBody;

import java.util.ArrayList;
import java.util.List;

/**
 * DeepSeek 联网搜索 Provider
 *
 * <p>API: POST https://api.deepseek.com/v1/tools/search
 * 鉴权: Bearer Token（DeepSeek 平台 API Key）
 * 响应 results[] 同时提供 snippet（约百字，面向展示）与 summary（约六百字，面向模型），
 * 优先取 summary 作为摘要。</p>
 *
 * @author Zm_Mmm
 * @since 2026-11-28
 */
public class DeepSeekSearchProvider extends AbstractSearchProvider {

    private static final String API_URL = "https://api.deepseek.com/v1/tools/search";

    /**
     * 上游 query 长度上限（含时间运算符）。上游按 Unicode 字符计数，这里按 UTF-16 单元计，只会偏保守
     */
    private static final int MAX_QUERY_CHARS = 128;

    public DeepSeekSearchProvider(KilacraftAI plugin) {
        super(plugin);
    }

    @Override
    public String getProviderName() {
        return "deepseek";
    }

    @Override
    public boolean isConfigured() {
        WebConfigManager cm = plugin.getWebConfigManager();
        return cm != null && cm.isDeepSeekConfigured();
    }

    @Override
    protected Request buildRequest(String query, int count, String recency) {
        WebConfigManager cm = plugin.getWebConfigManager();
        String apiKey = cm != null ? cm.getDeepSeekApiKey() : "";

        JsonObject json = new JsonObject();
        json.addProperty("query", buildQuery(query, recency));
        json.addProperty("count", count);
        // 不取正文：summary 已是面向模型的摘要，content 会显著放大响应体积
        json.addProperty("need_content", false);

        RequestBody body = createJsonBody(json.toString());
        return new Request.Builder().url(API_URL).header("Authorization", "Bearer " + apiKey).header("Content-Type", "application/json").post(body).build();
    }

    @Override
    protected List<SearchResult> parseResults(JsonObject responseJson, int maxCount) {
        List<SearchResult> results = new ArrayList<>();
        var items = getJsonArray(responseJson, "results");
        int limit = Math.min(items.size(), maxCount);
        for (int i = 0; i < limit; i++) {
            JsonObject item = items.get(i).getAsJsonObject();
            String title = getJsonString(item, "title");
            String url = getJsonString(item, "url");
            String snippet = getJsonString(item, "summary");
            if (snippet.isEmpty()) {
                snippet = getJsonString(item, "snippet");
            }
            if (title.isEmpty() && url.isEmpty()) continue;
            results.add(new SearchResult(title, url, snippet));
        }
        return results;
    }

    /**
     * 上游无独立时间范围参数，用其支持的时间运算符把 recency 拼进 query
     */
    private static String buildQuery(String query, String recency) {
        String startDate = computeStartDate(recency);
        if (startDate == null) {
            return truncate(query, MAX_QUERY_CHARS);
        }
        // 运算符拼在末尾，截断只能落在搜索词上，否则被砍掉的是时间过滤本身
        String operator = " after:" + startDate;
        return truncate(query, MAX_QUERY_CHARS - operator.length()) + operator;
    }

    private static String truncate(String text, int maxChars) {
        return text.length() > maxChars ? text.substring(0, maxChars) : text;
    }
}