package com.dataresearch.agent.service;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FallbackAiSearchServiceTest {

    private final AtomicInteger fallbackCalls = new AtomicInteger();

    private final AiSearchService exa = query -> {
        fallbackCalls.incrementAndGet();
        return new AiSearchService.AiSearchResult("", List.of(
                new AiSearchService.WebSource("E", "https://example.org/exa", "s", "")));
    };

    @Test
    void primarySuccessDoesNotCallFallback() {
        AiSearchService tavily = query -> new AiSearchService.AiSearchResult("", List.of(
                new AiSearchService.WebSource("T", "https://example.org/tavily", "s", "")));

        var result = new FallbackAiSearchService("tavily", tavily, "exa", exa).search("q");

        assertEquals("tavily", result.provider());
        assertEquals("", result.fallbackReason());
        assertEquals("https://example.org/tavily", result.sources().get(0).url());
        assertEquals(0, fallbackCalls.get());
    }

    @Test
    void primaryFailureSwitchesToFallbackAndRecordsWhy() {
        AiSearchService tavily = query -> {
            throw new IllegalStateException("432 usage limit exceeded");
        };

        var result = new FallbackAiSearchService("tavily", tavily, "exa", exa).search("q");

        assertEquals("exa", result.provider());
        assertTrue(result.fallbackReason().contains("tavily 失败: 432 usage limit exceeded"));
        assertEquals("https://example.org/exa", result.sources().get(0).url());
        assertEquals(1, fallbackCalls.get());
    }

    @Test
    void bothFailingReportsBothReasons() {
        AiSearchService tavily = query -> {
            throw new IllegalStateException("timeout");
        };
        AiSearchService brokenExa = query -> {
            throw new IllegalStateException("401 invalid key");
        };

        var exception = assertThrows(IllegalStateException.class,
                () -> new FallbackAiSearchService("tavily", tavily, "exa", brokenExa).search("q"));

        assertTrue(exception.getMessage().contains("tavily 失败: timeout"));
        assertTrue(exception.getMessage().contains("exa 也失败: 401 invalid key"));
        assertEquals(1, exception.getSuppressed().length);
    }

    @Test
    void invalidQueryIsNotRetriedOnFallback() {
        AiSearchService tavily = query -> {
            throw new IllegalArgumentException("query 不能为空");
        };

        assertThrows(IllegalArgumentException.class,
                () -> new FallbackAiSearchService("tavily", tavily, "exa", exa).search(" "));
        assertEquals(0, fallbackCalls.get());
    }

    @Test
    void afterPrimaryFailureItIsSkippedUntilCooldownEnds() {
        AtomicInteger primaryCalls = new AtomicInteger();
        AiSearchService tavily = query -> {
            primaryCalls.incrementAndGet();
            throw new IllegalStateException("Read timed out");
        };
        long[] now = {0};
        var service = new FallbackAiSearchService("tavily", tavily, "exa", exa, 60_000, () -> now[0]);

        service.search("q1");
        now[0] += 30_000_000_000L; // 30 秒后,仍在 60 秒冷却期内
        var cooled = service.search("q2");

        assertEquals(1, primaryCalls.get());
        assertEquals("exa", cooled.provider());
        assertTrue(cooled.fallbackReason().contains("tavily 冷却中"), cooled.fallbackReason());
        assertTrue(cooled.fallbackReason().contains("Read timed out"), cooled.fallbackReason());

        now[0] += 31_000_000_000L; // 冷却结束,重新试 Tavily
        service.search("q3");
        assertEquals(2, primaryCalls.get());
        assertEquals(3, fallbackCalls.get());
    }

    @Test
    void primarySuccessAfterCooldownClosesIt() {
        AtomicInteger primaryCalls = new AtomicInteger();
        AiSearchService flaky = query -> {
            if (primaryCalls.incrementAndGet() == 1) {
                throw new IllegalStateException("502");
            }
            return new AiSearchService.AiSearchResult("", List.of(
                    new AiSearchService.WebSource("T", "https://example.org/tavily", "s", "")));
        };
        long[] now = {0};
        var service = new FallbackAiSearchService("tavily", flaky, "exa", exa, 1_000, () -> now[0]);

        service.search("q1");
        now[0] += 2_000_000_000L;
        assertEquals("tavily", service.search("q2").provider());
        assertEquals("tavily", service.search("q3").provider());
        assertEquals(3, primaryCalls.get());
    }

    @Test
    void zeroCooldownTriesPrimaryEveryTime() {
        AtomicInteger primaryCalls = new AtomicInteger();
        AiSearchService tavily = query -> {
            primaryCalls.incrementAndGet();
            throw new IllegalStateException("down");
        };
        var service = new FallbackAiSearchService("tavily", tavily, "exa", exa, 0);

        service.search("q1");
        service.search("q2");

        assertEquals(2, primaryCalls.get());
    }

    @Test
    void withoutFallbackPrimaryErrorPropagatesUnchanged() {
        IllegalStateException original = new IllegalStateException("down");
        AiSearchService tavily = query -> {
            throw original;
        };

        var exception = assertThrows(IllegalStateException.class,
                () -> new FallbackAiSearchService("tavily", tavily, "", null).search("q"));
        assertSame(original, exception);
    }
}
