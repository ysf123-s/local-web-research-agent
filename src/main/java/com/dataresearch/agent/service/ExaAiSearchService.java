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
 * 调用 Exa 的 REST 搜索接口（POST /search）。
 * Exa 返回结果列表，highlights 作为搜索片段；带来源链接的可读片段可以参与证据判断。
 * 是否读取了网页本身由 fetchStatus 单独记录，网页原文由 {@link WebPageFetcher} 等抓取组件获取。
 * research.web-search.provider 或 fallback-provider 为 "exa" 时，由 AiSearchConfig 创建。
 */
public final class ExaAiSearchService implements AiSearchService {

    private static final int CONNECT_TIMEOUT_MILLIS = 2000;
    private static final int MAX_NUM_RESULTS = 100;

    private final RestClient restClient;
    private final ObjectMapper mapper;
    private final AiSearchProperties searchProperties;
    private final ExaSearchProperties properties;

    public ExaAiSearchService(
            RestClient.Builder restClientBuilder,
            ObjectMapper mapper,
            AiSearchProperties searchProperties,
            ExaSearchProperties properties) {
        // 不设超时时 JDK 客户端会一直等。clone() 避免影响共享 builder 的其他使用者。
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(CONNECT_TIMEOUT_MILLIS);
        requestFactory.setReadTimeout(Math.max(1, properties.getReadTimeoutMillis()));
        this.restClient = restClientBuilder.clone().requestFactory(requestFactory).build();
        this.mapper = mapper;
        this.searchProperties = searchProperties;
        this.properties = properties;
    }

    @Override
    public AiSearchResult search(String query) {
        validateConfiguration(query);

        Map<String, Object> request = new LinkedHashMap<>();
        request.put("query", query);
        request.put("type", properties.getType());
        request.put("numResults", Math.min(properties.getNumResults(), MAX_NUM_RESULTS));
        // highlights 与搜索同价;不要 text 全文,正文由后续网页核查读取。
        request.put("contents", Map.of("highlights",
                Map.of("maxCharacters", properties.getHighlightMaxCharacters())));

        String response = restClient.post()
                .uri(properties.getEndpoint())
                .contentType(MediaType.APPLICATION_JSON)
                .header("x-api-key", properties.getApiKey())
                .body(request)
                .retrieve()
                .body(String.class);

        if (response == null || response.isBlank()) {
            throw new IllegalStateException("Exa 搜索接口返回了空响应");
        }
        JsonNode root;
        try {
            root = mapper.readTree(response);
        }
        catch (Exception exception) {
            throw new IllegalStateException("无法解析 Exa 搜索响应", exception);
        }
        // 只包装 JSON 解析错误；"没有来源"等语义错误原样抛出,便于排查。
        return parse(root);
    }

    private void validateConfiguration(String query) {
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("Exa 搜索 query 不能为空");
        }
        if (!searchProperties.isEnabled()) {
            throw new IllegalStateException("AI 搜索未启用: research.web-search.enabled=false");
        }
        if (properties.getApiKey().isBlank()) {
            throw new IllegalStateException("Exa 搜索缺少 api-key 配置(research.web-search.exa.api-key)");
        }
        if (properties.getEndpoint().isBlank()) {
            throw new IllegalStateException("Exa 搜索缺少 endpoint 配置");
        }
        if (properties.getNumResults() < 1 || properties.getHighlightMaxCharacters() < 1) {
            throw new IllegalStateException("Exa num-results 和 highlight-max-characters 必须大于 0");
        }
    }

    private AiSearchResult parse(JsonNode root) {
        List<WebSource> sources = new ArrayList<>();
        Set<String> urls = new HashSet<>();

        JsonNode results = root.path("results");
        if (results.isArray()) {
            for (JsonNode result : results) {
                String url = text(result.path("url"));
                if (url.isBlank() || !urls.add(UrlKeys.key(url))) {
                    continue;
                }
                sources.add(new WebSource(
                        text(result.path("title")),
                        url,
                        snippet(result),
                        text(result.path("publishedDate"))));
            }
        }

        if (sources.isEmpty()) {
            throw new IllegalStateException("Exa 搜索响应没有来源");
        }
        // Exa 不生成总结答案,answer 为空。
        return new AiSearchResult("", sources);
    }

    private String snippet(JsonNode result) {
        JsonNode highlights = result.path("highlights");
        if (highlights.isArray()) {
            StringBuilder joined = new StringBuilder();
            for (JsonNode highlight : highlights) {
                String value = text(highlight);
                if (!value.isBlank()) {
                    if (!joined.isEmpty()) {
                        joined.append(" … ");
                    }
                    joined.append(value.strip());
                }
            }
            if (!joined.isEmpty()) {
                return joined.toString();
            }
        }
        return text(result.path("summary"));
    }

    private String text(JsonNode node) {
        return node.isTextual() ? node.asText() : "";
    }
}
