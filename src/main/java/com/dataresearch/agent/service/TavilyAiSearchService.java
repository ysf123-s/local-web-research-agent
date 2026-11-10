package com.dataresearch.agent.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 调用 Tavily 的 REST 搜索接口（POST /search），读取结构化结果列表及可选的总结答案。
 * 带来源链接的可读 content 片段可以参与证据判断；是否读取网页本身由 fetchStatus 单独记录。
 * 需要核查网页时，由 {@link WebPageFetcher} 等抓取组件获取原文。
 * Tavily 是默认供应商；research.web-search.provider 或 fallback-provider 为 "tavily" 时，
 * 由 AiSearchConfig 创建。
 * Tavily 专用开关（search_depth、max_results、include_answer、topic、days 等）
 * 放在 research.web-search.extra-body 中。
 */
public final class TavilyAiSearchService implements AiSearchService {

    private static final String DEFAULT_ENDPOINT = "https://api.tavily.com/search";
    private static final int CONNECT_TIMEOUT_MILLIS = 2000;

    private final RestClient restClient;
    private final ObjectMapper mapper;
    private final AiSearchProperties properties;

    public TavilyAiSearchService(
            RestClient.Builder restClientBuilder,
            ObjectMapper mapper,
            AiSearchProperties properties) {
        // Tavily /search 没有服务端 timeout 参数,只能在客户端限制;
        // 不设时 JDK 客户端会一直等。clone() 避免影响共享 builder 的其他使用者。
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(CONNECT_TIMEOUT_MILLIS);
        requestFactory.setReadTimeout(Math.max(1, properties.getReadTimeoutMillis()));
        this.restClient = restClientBuilder.clone().requestFactory(requestFactory).build();
        this.mapper = mapper;
        this.properties = properties;
    }

    @Override
    public AiSearchResult search(String query) {
        validateConfiguration(query);

        Map<String, Object> request = new LinkedHashMap<>();
        request.put("query", query);
        // search_depth / max_results / include_answer / topic 等参数放在 extra-body 里。
        request.putAll(properties.getExtraBody());

        String endpoint = properties.getEndpoint().isBlank()
                ? DEFAULT_ENDPOINT : properties.getEndpoint();

        String response = restClient.post()
                .uri(endpoint)
                .contentType(MediaType.APPLICATION_JSON)
                .headers(headers -> headers.setBearerAuth(properties.getApiKey()))
                .body(request)
                .retrieve()
                .body(String.class);

        if (response == null || response.isBlank()) {
            throw new IllegalStateException("Tavily 搜索接口返回了空响应");
        }
        JsonNode root;
        try {
            root = mapper.readTree(response);
        }
        catch (Exception exception) {
            throw new IllegalStateException("无法解析 Tavily 搜索响应", exception);
        }
        // 只包装 JSON 解析错误；"没有答案或来源"等语义错误原样抛出,便于排查。
        return parse(root);
    }

    private void validateConfiguration(String query) {
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("Tavily 搜索 query 不能为空");
        }
        if (!properties.isEnabled()) {
            throw new IllegalStateException("AI 搜索未启用: research.web-search.enabled=false");
        }
        if (properties.getApiKey().isBlank()) {
            throw new IllegalStateException("Tavily 搜索缺少 api-key 配置");
        }
    }

    private AiSearchResult parse(JsonNode root) {
        // include_answer=true 时 Tavily 会给一段总结;默认关闭时该字段是 JSON null,须当作空。
        JsonNode answerNode = root.path("answer");
        String answer = answerNode.isTextual() ? answerNode.asText() : "";
        List<WebSource> sources = new ArrayList<>();
        Set<String> urls = new HashSet<>();

        JsonNode results = root.path("results");
        if (results.isArray()) {
            for (JsonNode result : results) {
                String url = text(result.path("url"));
                if (url.isBlank() || !urls.add(UrlKeys.key(url))) {
                    continue;
                }
                // published_date 仅在 topic=news 时出现,普通搜索缺省为空。
                sources.add(new WebSource(
                        text(result.path("title")),
                        url,
                        text(result.path("content")),
                        text(result.path("published_date"))));
            }
        }

        if (answer.isBlank() && sources.isEmpty()) {
            throw new IllegalStateException("Tavily 搜索响应没有答案或来源");
        }
        return new AiSearchResult(answer, sources);
    }

    private String text(JsonNode node) {
        return node.isTextual() ? node.asText() : "";
    }
}
