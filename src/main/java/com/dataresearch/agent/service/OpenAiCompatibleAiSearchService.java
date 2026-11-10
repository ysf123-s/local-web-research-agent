package com.dataresearch.agent.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.util.HashSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 调用接收 OpenAI 兼容对话请求的 AI 搜索端点。
 * 供应商专用开关放在 research.web-search.extra-body 中。
 * 默认不启用；只有 provider 或 fallback-provider 明确设为 "openai-compatible" 时，
 * 才由 AiSearchConfig 创建。
 */
public final class OpenAiCompatibleAiSearchService implements AiSearchService {

    private static final int CONNECT_TIMEOUT_MILLIS = 2000;

    private final RestClient restClient;
    private final ObjectMapper mapper;
    private final AiSearchProperties properties;

    public OpenAiCompatibleAiSearchService(
            RestClient.Builder restClientBuilder,
            ObjectMapper mapper,
            AiSearchProperties properties) {
        // 聊天式搜索要先联网搜再生成答案,比 Tavily 慢,读取超时单独配置(默认 30 秒);
        // 不设时 JDK 客户端会一直等。clone() 避免影响共享 builder 的其他使用者。
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(CONNECT_TIMEOUT_MILLIS);
        requestFactory.setReadTimeout(Math.max(1, properties.getChatReadTimeoutMillis()));
        this.restClient = restClientBuilder.clone().requestFactory(requestFactory).build();
        this.mapper = mapper;
        this.properties = properties;
    }

    @Override
    public AiSearchResult search(String query) {
        validateConfiguration(query);

        Map<String, Object> request = new java.util.LinkedHashMap<>();
        request.put("model", properties.getModel());
        request.put("messages", List.of(Map.of("role", "user", "content", query)));
        request.put("max_tokens", properties.getMaxTokens());
        request.putAll(properties.getExtraBody());

        String response = restClient.post()
                .uri(properties.getEndpoint())
                .contentType(MediaType.APPLICATION_JSON)
                .headers(headers -> headers.setBearerAuth(properties.getApiKey()))
                .body(request)
                .retrieve()
                .body(String.class);

        if (response == null || response.isBlank()) {
            throw new IllegalStateException("AI 搜索接口返回了空响应");
        }
        try {
            return parse(mapper.readTree(response));
        }
        catch (Exception exception) {
            throw new IllegalStateException("无法解析 AI 搜索响应", exception);
        }
    }

    private void validateConfiguration(String query) {
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("AI 搜索 query 不能为空");
        }
        if (!properties.isEnabled()) {
            throw new IllegalStateException("AI 搜索未启用: research.web-search.enabled=false");
        }
        if (properties.getEndpoint().isBlank()
                || properties.getApiKey().isBlank()
                || properties.getModel().isBlank()) {
            throw new IllegalStateException("AI 搜索缺少 endpoint、api-key 或 model 配置");
        }
        if (properties.getMaxTokens() < 1) {
            throw new IllegalStateException("AI 搜索 max-tokens 必须大于 0");
        }
    }

    private AiSearchResult parse(JsonNode root) {
        String answer = messageText(root.path("choices").path(0).path("message").path("content"));
        List<AiSearchService.WebSource> sources = new ArrayList<>();
        Set<String> urls = new HashSet<>();

        collectResults(root.path("search_info").path("search_results"), sources, urls);
        collectResults(root.path("search_results"), sources, urls);
        collectCitations(root.path("citations"), sources, urls);

        if (answer.isBlank() && sources.isEmpty()) {
            throw new IllegalStateException("AI 搜索响应没有答案或来源");
        }
        return new AiSearchResult(answer, sources);
    }

    private void collectResults(JsonNode results,
            List<AiSearchService.WebSource> sources,
            Set<String> urls) {
        if (!results.isArray()) {
            return;
        }
        for (JsonNode result : results) {
            String url = firstText(result, "url", "link");
            if (url.isBlank() || !urls.add(UrlKeys.key(url))) {
                continue;
            }
            sources.add(new AiSearchService.WebSource(
                    firstText(result, "title", "name"),
                    url,
                    firstText(result, "content", "snippet", "summary", "abstract"),
                    firstText(result, "datePublished", "published_at", "date")));
        }
    }

    private void collectCitations(JsonNode citations,
            List<AiSearchService.WebSource> sources,
            Set<String> urls) {
        if (!citations.isArray()) {
            return;
        }
        for (JsonNode citation : citations) {
            if (citation.isTextual() && !citation.asText().isBlank() && urls.add(UrlKeys.key(citation.asText()))) {
                sources.add(new AiSearchService.WebSource("", citation.asText(), "", ""));
            }
        }
    }

    private String firstText(JsonNode node, String... fields) {
        for (String field : fields) {
            JsonNode value = node.path(field);
            if (value.isTextual() && !value.asText().isBlank()) {
                return value.asText();
            }
        }
        return "";
    }

    private String messageText(JsonNode node) {
        if (node.isTextual()) {
            return node.asText();
        }
        if (!node.isArray()) {
            return "";
        }
        StringBuilder result = new StringBuilder();
        for (JsonNode part : node) {
            String text = firstText(part, "text", "content");
            if (!text.isBlank()) {
                if (!result.isEmpty()) {
                    result.append('\n');
                }
                result.append(text);
            }
        }
        return result.toString();
    }
}
