package com.dataresearch.agent.service;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/** 供不绑定具体供应商的 OpenAI 兼容适配器使用的通用配置。 */
@Component
@ConfigurationProperties(prefix = "research.web-search")
public class AiSearchProperties {

    private boolean enabled;
    /** 选择启用的 AiSearchService 实现：tavily、exa 或 openai-compatible。 */
    private String provider = "tavily";
    /** 主供应商失败时使用的后备供应商；留空表示不启用后备。 */
    private String fallbackProvider = "";
    /** 主供应商失败后，在这段时间内直接使用后备供应商；设为 0 可关闭冷却期。 */
    private long fallbackCooldownMillis = 300000;
    private String endpoint = "";
    private String apiKey = "";
    private String model = "";
    private int maxTokens = 4000;
    /** 连接建立后，等待搜索响应的最长时间（Tavily 适配器）。 */
    private int readTimeoutMillis = 10000;
    /** 对话式适配器的最长等待时间：端点需要先搜索再生成回答，因此通常更慢。 */
    private int chatReadTimeoutMillis = 30000;
    private Map<String, Object> extraBody = new LinkedHashMap<>();

    public int getReadTimeoutMillis() {
        return readTimeoutMillis;
    }

    public void setReadTimeoutMillis(int readTimeoutMillis) {
        this.readTimeoutMillis = readTimeoutMillis;
    }

    public int getChatReadTimeoutMillis() {
        return chatReadTimeoutMillis;
    }

    public void setChatReadTimeoutMillis(int chatReadTimeoutMillis) {
        this.chatReadTimeoutMillis = chatReadTimeoutMillis;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public String getProvider() {
        return provider;
    }

    public void setProvider(String provider) {
        this.provider = provider == null || provider.isBlank() ? "tavily" : provider.trim();
    }

    public String getFallbackProvider() {
        return fallbackProvider;
    }

    public void setFallbackProvider(String fallbackProvider) {
        this.fallbackProvider = fallbackProvider == null ? "" : fallbackProvider.trim();
    }

    public long getFallbackCooldownMillis() {
        return fallbackCooldownMillis;
    }

    public void setFallbackCooldownMillis(long fallbackCooldownMillis) {
        this.fallbackCooldownMillis = fallbackCooldownMillis;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getEndpoint() {
        return endpoint;
    }

    public void setEndpoint(String endpoint) {
        this.endpoint = endpoint;
    }

    public String getApiKey() {
        return apiKey;
    }

    public void setApiKey(String apiKey) {
        this.apiKey = apiKey;
    }

    public String getModel() {
        return model;
    }

    public void setModel(String model) {
        this.model = model;
    }

    public int getMaxTokens() {
        return maxTokens;
    }

    public void setMaxTokens(int maxTokens) {
        this.maxTokens = maxTokens;
    }

    public Map<String, Object> getExtraBody() {
        return extraBody;
    }

    public void setExtraBody(Map<String, Object> extraBody) {
        this.extraBody = extraBody == null ? new LinkedHashMap<>() : new LinkedHashMap<>(extraBody);
    }
}
