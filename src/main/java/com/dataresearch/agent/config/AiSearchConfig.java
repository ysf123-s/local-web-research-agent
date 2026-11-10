package com.dataresearch.agent.config;

import com.dataresearch.agent.service.AiSearchProperties;
import com.dataresearch.agent.service.AiSearchService;
import com.dataresearch.agent.service.ExaAiSearchService;
import com.dataresearch.agent.service.ExaSearchProperties;
import com.dataresearch.agent.service.FallbackAiSearchService;
import com.dataresearch.agent.service.OpenAiCompatibleAiSearchService;
import com.dataresearch.agent.service.TavilyAiSearchService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

/**
 * 为研究图组装唯一使用的 AiSearchService：
 * 优先调用 research.web-search.provider 指定的供应商；失败后由 research.web-search.fallback-provider 接替。
 */
@Configuration
public class AiSearchConfig {

    @Bean
    public AiSearchService aiSearchService(
            RestClient.Builder restClientBuilder,
            ObjectMapper mapper,
            AiSearchProperties properties,
            ExaSearchProperties exaProperties) {
        String primaryName = properties.getProvider();
        AiSearchService primary = create(primaryName, restClientBuilder, mapper, properties, exaProperties);
        String fallbackName = properties.getFallbackProvider();
        AiSearchService fallback = fallbackName.isBlank() || fallbackName.equals(primaryName)
                ? null : create(fallbackName, restClientBuilder, mapper, properties, exaProperties);
        return new FallbackAiSearchService(primaryName, primary, fallbackName, fallback,
                properties.getFallbackCooldownMillis());
    }

    static AiSearchService create(String provider,
            RestClient.Builder restClientBuilder,
            ObjectMapper mapper,
            AiSearchProperties properties,
            ExaSearchProperties exaProperties) {
        return switch (provider) {
            case "tavily" -> new TavilyAiSearchService(restClientBuilder, mapper, properties);
            case "exa" -> new ExaAiSearchService(restClientBuilder, mapper, properties, exaProperties);
            case "openai-compatible" -> new OpenAiCompatibleAiSearchService(restClientBuilder, mapper, properties);
            default -> throw new IllegalStateException(
                    "未知的搜索供应商: " + provider + "(可选 tavily | exa | openai-compatible)");
        };
    }
}
