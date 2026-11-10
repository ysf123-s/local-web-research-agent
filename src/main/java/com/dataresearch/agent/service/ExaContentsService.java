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
import java.util.regex.Pattern;

/**
 * 调用 Exa 的 REST 内容接口（POST /contents），获取一个 URL 的网页文本。
 * Exa 以 Markdown 格式返回网页；去掉格式标记后，保留网页原文段落。
 * 在 Tavily Extract 之后尝试。
 */
@Service
@Order(2)
public final class ExaContentsService implements PageTextExtractor {

    private static final int MAX_CONNECT_MILLIS = 2000;
    private static final Pattern LINK = Pattern.compile("!?\\[([^\\]]*)]\\([^)]*\\)");
    private static final Pattern HEADING_OR_BULLET = Pattern.compile("(?m)^[ \\t]{0,3}(?:#{1,6}[ \\t]+|[-*+][ \\t]+|>[ \\t]?)");
    private static final Pattern EMPHASIS = Pattern.compile("\\*\\*|__|`");

    private final RestClient.Builder restClientBuilder;
    private final ObjectMapper mapper;
    private final ExaContentsProperties properties;

    public ExaContentsService(
            RestClient.Builder restClientBuilder,
            ObjectMapper mapper,
            ExaContentsProperties properties) {
        // 使用 clone()，避免单次调用的超时设置影响共享构建器的其他使用者。
        this.restClientBuilder = restClientBuilder.clone();
        this.mapper = mapper;
        this.properties = properties;
    }

    @Override
    public String name() {
        return "exa-contents";
    }

    @Override
    public boolean isAvailable() {
        return properties.isEnabled() && !properties.getApiKey().isBlank()
                && !properties.getEndpoint().isBlank();
    }

    /** timeLimitMillis 限制连接和等待响应的总时长；web-extract.exa.timeout-millis 是配置上限。 */
    @Override
    public String extract(String url, long timeLimitMillis) {
        if (url == null || url.isBlank()) {
            throw new IllegalArgumentException("Exa Contents url 不能为空");
        }
        if (!isAvailable()) {
            throw new IllegalStateException("Exa Contents 未启用或缺少 api-key");
        }
        int limit = (int) Math.max(2, Math.min(properties.getTimeoutMillis(), timeLimitMillis));
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("urls", List.of(url));
        request.put("text", Map.of("maxCharacters", Math.max(1, properties.getTextMaxCharacters())));
        if (properties.getMaxAgeHours() != null) {
            request.put("maxAgeHours", properties.getMaxAgeHours());
        }
        // 需要现抓时让 Exa 在我们的时限内结束；接口要求大于 0，上限 90 秒。
        request.put("livecrawlTimeout", Math.max(1, Math.min(90000, limit - 1000)));

        String response = client(limit).post()
                .uri(properties.getEndpoint())
                .contentType(MediaType.APPLICATION_JSON)
                .header("x-api-key", properties.getApiKey())
                .body(request)
                .retrieve()
                .body(String.class);

        if (response == null || response.isBlank()) {
            throw new IllegalStateException("Exa Contents 返回了空响应");
        }
        JsonNode root;
        try {
            root = mapper.readTree(response);
        }
        catch (Exception exception) {
            throw new IllegalStateException("无法解析 Exa Contents 响应", exception);
        }
        return parse(root);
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
        JsonNode status = root.path("statuses").path(0);
        if ("error".equals(status.path("status").asText(""))) {
            JsonNode error = status.path("error");
            String tag = error.path("tag").isTextual() ? error.path("tag").asText() : "未知原因";
            JsonNode http = error.path("httpStatusCode");
            throw new IllegalStateException("Exa Contents 失败: " + tag
                    + (http.isNumber() ? "（HTTP " + http.asInt() + "）" : ""));
        }
        JsonNode text = root.path("results").path(0).path("text");
        if (text.isTextual() && !text.asText().isBlank()) {
            return plainText(text.asText());
        }
        throw new IllegalStateException("Exa Contents 没有返回正文");
    }

    /** 去掉 Exa 添加的 Markdown 标记（链接、标题、列表、粗体），保留文字内容。 */
    static String plainText(String markdown) {
        String text = LINK.matcher(markdown).replaceAll("$1");
        text = HEADING_OR_BULLET.matcher(text).replaceAll("");
        return EMPHASIS.matcher(text).replaceAll("");
    }
}
