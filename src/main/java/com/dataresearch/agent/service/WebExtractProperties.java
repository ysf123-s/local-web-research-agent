package com.dataresearch.agent.service;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** 网页提取后备配置，仅在直接使用 Jsoup 抓取失败时使用。 */
@Component
@ConfigurationProperties(prefix = "research.web-extract")
public class WebExtractProperties {

    private boolean enabled;
    private String endpoint = "https://api.tavily.com/extract";
    private String apiKey = "";
    /** basic：每成功提取 5 个 URL 消耗 1 个额度单位；advanced 消耗 2 个。失败的 URL 不计费。 */
    private String extractDepth = "basic";
    private int timeoutMillis = 15000;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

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

    public String getExtractDepth() {
        return extractDepth;
    }

    public void setExtractDepth(String extractDepth) {
        this.extractDepth = extractDepth == null || extractDepth.isBlank() ? "basic" : extractDepth.trim();
    }

    public int getTimeoutMillis() {
        return timeoutMillis;
    }

    public void setTimeoutMillis(int timeoutMillis) {
        this.timeoutMillis = timeoutMillis;
    }
}
