package com.dataresearch.agent.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 调用 Tavily 的 REST 提取接口（POST /extract），读取一个 URL。
 * 返回网页自身的原文，而非模型生成的摘要，因此选出的段落仍可作为证据；
 * 调用方必须记录 fetchedBy = "tavily-extract"。
 */
@Service
@Order(1)
public final class TavilyExtractService implements PageTextExtractor {

    /** 连接 API 主机通常较快，将剩余时限留给 Tavily 的处理过程。 */
    private static final int MAX_CONNECT_MILLIS = 2000;
    /** 服务端超时比客户端超时提前这段时间结束，为返回响应留出时间。 */
    private static final int SERVER_TIMEOUT_MARGIN_MILLIS = 1000;

    private final RestClient.Builder restClientBuilder;
    private final ObjectMapper mapper;
    private final WebExtractProperties properties;

    public TavilyExtractService(
            RestClient.Builder restClientBuilder,
            ObjectMapper mapper,
            WebExtractProperties properties) {
        // 使用 clone()，避免单次调用的超时设置影响共享构建器的其他使用者。
        this.restClientBuilder = restClientBuilder.clone();
        this.mapper = mapper;
        this.properties = properties;
    }

    @Override
    public String name() {
        return "tavily-extract";
    }

    /** 只有显式启用且已配置密钥时，才使用此后备服务。 */
    @Override
    public boolean isAvailable() {
        return properties.isEnabled() && !properties.getApiKey().isBlank()
                && !properties.getEndpoint().isBlank();
    }

    public String extract(String url) {
        return extract(url, properties.getTimeoutMillis());
    }

    /**
     * 返回提取出的纯文本；无法读取 URL 时，抛出包含 Tavily 失败原因的异常。
     * timeLimitMillis 限制连接和等待响应的总时长；web-extract.timeout-millis 是配置上限。
     */
    @Override
    public String extract(String url, long timeLimitMillis) {
        if (url == null || url.isBlank()) {
            throw new IllegalArgumentException("Tavily Extract url 不能为空");
        }
        if (!isAvailable()) {
            throw new IllegalStateException("Tavily Extract 未启用或缺少 api-key");
        }
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("urls", List.of(url));
        request.put("extract_depth", properties.getExtractDepth());
        request.put("format", "text");

        int limit = (int) Math.max(2, Math.min(properties.getTimeoutMillis(), timeLimitMillis));
        // 告诉 Tavily 服务端同样的时限（接口要求 1~60 秒），比客户端早约 1 秒结束，
        // 让它返回正常的失败结果，而不是在客户端放弃后还继续抓。
        request.put("timeout", serverTimeoutSeconds(limit));
        String response = client(limit).post()
                .uri(properties.getEndpoint())
                .contentType(MediaType.APPLICATION_JSON)
                .headers(headers -> headers.setBearerAuth(properties.getApiKey()))
                .body(request)
                .retrieve()
                .body(String.class);

        if (response == null || response.isBlank()) {
            throw new IllegalStateException("Tavily Extract 返回了空响应");
        }
        JsonNode root;
        try {
            root = mapper.readTree(response);
        }
        catch (Exception exception) {
            throw new IllegalStateException("无法解析 Tavily Extract 响应", exception);
        }
        return parse(root);
    }

    static double serverTimeoutSeconds(int limitMillis) {
        double seconds = (limitMillis - SERVER_TIMEOUT_MARGIN_MILLIS) / 1000.0;
        return Math.max(1.0, Math.min(60.0, seconds));
    }

    /** 连接超时与读取超时之和不超过限制，避免单次调用超过总时限。 */
    private RestClient client(int limitMillis) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        int connect = Math.max(1, Math.min(MAX_CONNECT_MILLIS, limitMillis / 2));
        requestFactory.setConnectTimeout(connect);
        requestFactory.setReadTimeout(Math.max(1, limitMillis - connect));
        return restClientBuilder.clone().requestFactory(requestFactory).build();
    }

    private String parse(JsonNode root) {
        JsonNode results = root.path("results");
        if (results.isArray()) {
            for (JsonNode result : results) {
                JsonNode content = result.path("raw_content");
                if (content.isTextual() && !content.asText().isBlank()) {
                    return content.asText();
                }
            }
        }
        JsonNode failed = root.path("failed_results");
        if (failed.isArray() && !failed.isEmpty()) {
            JsonNode error = failed.get(0).path("error");
            throw new IllegalStateException("Tavily Extract 失败: "
                    + (error.isTextual() ? error.asText() : "未知原因"));
        }
        throw new IllegalStateException("Tavily Extract 没有返回正文");
    }
}
