package com.dataresearch.agent.service;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** 第二个网页提取后备服务：Exa /contents，在 Tavily Extract 之后尝试。 */
@Component
@ConfigurationProperties(prefix = "research.web-extract.exa")
public class ExaContentsProperties {

    private boolean enabled;
    private String endpoint = "https://api.exa.ai/contents";
    private String apiKey = "";
    /** 向服务请求的网页文本长度上限；在本地从这些文本中筛选段落并排序。 */
    private int textMaxCharacters = 20000;
    /**
     * Exa 缓存副本的新鲜度，单位为小时。默认值 null 表示不发送此参数：
     * Exa 优先返回缓存，只有没有缓存时才实时抓取。设为 0 表示强制实时抓取。
     */
    private Integer maxAgeHours;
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

    public int getTextMaxCharacters() {
        return textMaxCharacters;
    }

    public void setTextMaxCharacters(int textMaxCharacters) {
        this.textMaxCharacters = textMaxCharacters;
    }

    public Integer getMaxAgeHours() {
        return maxAgeHours;
    }

    public void setMaxAgeHours(Integer maxAgeHours) {
        this.maxAgeHours = maxAgeHours;
    }

    public int getTimeoutMillis() {
        return timeoutMillis;
    }

    public void setTimeoutMillis(int timeoutMillis) {
        this.timeoutMillis = timeoutMillis;
    }
}
