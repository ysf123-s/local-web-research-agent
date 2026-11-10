package com.dataresearch.agent.service;

import com.dataresearch.agent.config.AiSearchConfig;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.BeanCreationException;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.MapPropertySource;
import org.springframework.web.client.RestClient;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** research.web-search.provider 和 fallback-provider 必须组装出唯一的 AiSearchService。 */
class AiSearchProviderSelectionTest {

    @Test
    void defaultsToTavilyWithoutFallback() {
        FallbackAiSearchService service = onlySearchService(Map.of());
        assertInstanceOf(TavilyAiSearchService.class, service.primary());
        assertNull(service.fallback());
    }

    @Test
    void tavilyPrimaryWithExaFallback() {
        FallbackAiSearchService service = onlySearchService(Map.of(
                "research.web-search.provider", "tavily",
                "research.web-search.fallback-provider", "exa"));
        assertInstanceOf(TavilyAiSearchService.class, service.primary());
        assertInstanceOf(ExaAiSearchService.class, service.fallback());
        assertEquals("exa", service.fallbackName());
        assertEquals(300000, service.cooldownMillis());
    }

    @Test
    void fallbackSameAsPrimaryIsIgnored() {
        FallbackAiSearchService service = onlySearchService(Map.of(
                "research.web-search.provider", "exa",
                "research.web-search.fallback-provider", "exa"));
        assertInstanceOf(ExaAiSearchService.class, service.primary());
        assertNull(service.fallback());
    }

    @Test
    void openAiCompatibleProviderWiresThatAdapter() {
        FallbackAiSearchService service = onlySearchService(
                Map.of("research.web-search.provider", "openai-compatible"));
        assertInstanceOf(OpenAiCompatibleAiSearchService.class, service.primary());
    }

    @Test
    void unknownProviderFailsAtStartup() {
        assertThrows(BeanCreationException.class,
                () -> onlySearchService(Map.of("research.web-search.fallback-provider", "bing")));
    }

    private FallbackAiSearchService onlySearchService(Map<String, Object> properties) {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources()
                    .addFirst(new MapPropertySource("test", properties));
            context.register(Infrastructure.class, AiSearchConfig.class);
            context.refresh();
            Map<String, AiSearchService> beans = context.getBeansOfType(AiSearchService.class);
            assertEquals(1, beans.size(), "wired: " + beans.keySet());
            return assertInstanceOf(FallbackAiSearchService.class, beans.values().iterator().next());
        }
    }

    @Configuration
    @EnableConfigurationProperties({AiSearchProperties.class, ExaSearchProperties.class})
    static class Infrastructure {

        @Bean
        RestClient.Builder restClientBuilder() {
            return RestClient.builder();
        }

        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper();
        }
    }
}
