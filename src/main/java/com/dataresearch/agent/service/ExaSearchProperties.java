package com.dataresearch.agent.service;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Exa 专用配置与 Tavily 的 endpoint、api-key、extra-body 分开保存，
 * 切换 research.web-search.provider 时，无需重写这些配置。
 */
@Component
@ConfigurationProperties(prefix = "research.web-search.exa")
public class ExaSearchProperties {

    private String endpoint = "https://api.exa.ai/search";
    private String apiKey = "";
    /** 可选 auto、fast、instant、deep 等类型；deep 系列耗时更长，费用更高。 */
    private String type = "auto";
    private int numResults = 5;
    /** 每个 URL 的 highlights 长度，用作搜索片段。 */
    private int highlightMaxCharacters = 500;
    private int readTimeoutMillis = 15000;

    public String getEndpoint() {
        return endpoint;
    }

    public void setEndpoint(String endpoint) {
        this.endpoint = endpoint == null ? "" : endpoint.trim();
    }

    public String getApiKey() {
        return apiKey;
    }

    public void setApiKey(String apiKey) {
        this.apiKey = apiKey == null ? "" : apiKey.trim();
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type == null || type.isBlank() ? "auto" : type.trim();
    }

    public int getNumResults() {
        return numResults;
    }

    public void setNumResults(int numResults) {
        this.numResults = numResults;
    }

    public int getHighlightMaxCharacters() {
        return highlightMaxCharacters;
    }

    public void setHighlightMaxCharacters(int highlightMaxCharacters) {
        this.highlightMaxCharacters = highlightMaxCharacters;
    }

    public int getReadTimeoutMillis() {
        return readTimeoutMillis;
    }

    public void setReadTimeoutMillis(int readTimeoutMillis) {
        this.readTimeoutMillis = readTimeoutMillis;
    }
}
