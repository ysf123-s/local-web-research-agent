package com.dataresearch.agent.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WebSourceCheckServiceTest {

    private static final String URL = "https://example.org/page";
    private static final String QUERY = "product release date";
    private static final long BUDGET = WebSourceCheckService.DEFAULT_CHECK_BUDGET_MILLIS;

    private final WebPageFetcher fetcher = mock(WebPageFetcher.class);
    private final TavilyExtractService extract = mock(TavilyExtractService.class);
    private final PageTextExtractor exa = mock(PageTextExtractor.class);
    private final AiSearchService.WebSource candidate =
            new AiSearchService.WebSource("page", URL, "candidate snippet", "");

    @BeforeEach
    void names() {
        when(extract.name()).thenReturn("tavily-extract");
        when(exa.name()).thenReturn("exa-contents");
    }

    @Test
    void tavilyFailureFallsThroughToExa() {
        when(fetcher.fetch(candidate, QUERY, BUDGET)).thenReturn(candidate.failed("HTTP 403"));
        when(fetcher.allowsUrl(URL)).thenReturn(true);
        when(extract.isAvailable()).thenReturn(true);
        when(exa.isAvailable()).thenReturn(true);
        when(extract.extract(eq(URL), anyLong())).thenThrow(new IllegalStateException("432 usage limit"));
        when(exa.extract(eq(URL), anyLong())).thenReturn(
                "The product release date was September 29, 2026, according to this report.");

        var result = new WebSourceCheckService(fetcher, List.of(extract, exa), BUDGET, System::nanoTime)
                .fetch(candidate, QUERY);

        assertTrue(result.isVerified());
        assertEquals("exa-contents", result.fetchedBy());
        assertTrue(result.content().contains("September 29, 2026"));
    }

    @Test
    void firstFallbackLeavesMinimumTimeForTheSecond() {
        // 直连 3 秒后剩 7 秒：Tavily 最多用 7 - 2 = 5 秒,再耗 5 秒后 Exa 拿剩下的 2 秒。
        long[] now = {0};
        when(fetcher.fetch(candidate, QUERY, BUDGET)).thenAnswer(invocation -> {
            now[0] += 3_000_000_000L;
            return candidate.failed("HTTP 403");
        });
        when(fetcher.allowsUrl(URL)).thenReturn(true);
        when(extract.isAvailable()).thenReturn(true);
        when(exa.isAvailable()).thenReturn(true);
        when(extract.extract(eq(URL), anyLong())).thenAnswer(invocation -> {
            now[0] += 5_000_000_000L;
            throw new IllegalStateException("timeout");
        });
        when(exa.extract(eq(URL), anyLong())).thenReturn(
                "The product release date was September 29, 2026, according to this report.");

        var result = new WebSourceCheckService(fetcher, List.of(extract, exa), BUDGET, () -> now[0])
                .fetch(candidate, QUERY);

        assertEquals("exa-contents", result.fetchedBy());
        verify(extract).extract(URL, 5000L);
        verify(exa).extract(URL, 2000L);
    }

    @Test
    void allFallbacksFailingListsEveryReason() {
        when(fetcher.fetch(candidate, QUERY, BUDGET)).thenReturn(candidate.failed("HTTP 403"));
        when(fetcher.allowsUrl(URL)).thenReturn(true);
        when(extract.isAvailable()).thenReturn(true);
        when(exa.isAvailable()).thenReturn(true);
        when(extract.extract(eq(URL), anyLong())).thenThrow(new IllegalStateException("432 usage limit"));
        when(exa.extract(eq(URL), anyLong())).thenThrow(new IllegalStateException("Exa Contents 失败: CRAWL_NOT_FOUND"));

        var result = new WebSourceCheckService(fetcher, List.of(extract, exa), BUDGET, System::nanoTime)
                .fetch(candidate, QUERY);

        assertEquals("FAILED", result.fetchStatus());
        assertTrue(result.fetchError().contains("直连抓取: HTTP 403"), result.fetchError());
        assertTrue(result.fetchError().contains("tavily-extract: 432 usage limit"), result.fetchError());
        assertTrue(result.fetchError().contains("exa-contents: Exa Contents 失败: CRAWL_NOT_FOUND"),
                result.fetchError());
    }

    @Test
    void unavailableTavilyGoesStraightToExa() {
        when(fetcher.fetch(candidate, QUERY, BUDGET)).thenReturn(candidate.failed("HTTP 403"));
        when(fetcher.allowsUrl(URL)).thenReturn(true);
        when(extract.isAvailable()).thenReturn(false);
        when(exa.isAvailable()).thenReturn(true);
        when(exa.extract(eq(URL), anyLong())).thenReturn(
                "The product release date was September 29, 2026, according to this report.");

        var result = new WebSourceCheckService(fetcher, List.of(extract, exa), BUDGET, System::nanoTime)
                .fetch(candidate, QUERY);

        assertEquals("exa-contents", result.fetchedBy());
        verify(exa).extract(URL, BUDGET);
        verify(extract, never()).extract(anyString(), anyLong());
    }

    @Test
    void directSuccessDoesNotCallExtract() {
        var direct = AiSearchService.WebSource.verified("page", URL, "candidate snippet", "",
                "verbatim passage", "jsoup");
        when(fetcher.fetch(candidate, QUERY, BUDGET)).thenReturn(direct);
        when(extract.isAvailable()).thenReturn(true);

        var result = new WebSourceCheckService(fetcher, extract).fetch(candidate, QUERY);

        assertSame(direct, result);
        verify(extract, never()).extract(anyString(), anyLong());
    }

    @Test
    void directFailureFallsBackToExtractAndKeepsVerbatimPassage() {
        when(fetcher.fetch(candidate, QUERY, BUDGET)).thenReturn(candidate.failed("HTTP 403"));
        when(fetcher.allowsUrl(URL)).thenReturn(true);
        when(extract.isAvailable()).thenReturn(true);
        when(extract.extract(eq(URL), anyLong())).thenReturn("""
                An unrelated introductory paragraph that is long enough to keep.
                The product release date was September 29, 2026, according to this report.
                """);

        var result = new WebSourceCheckService(fetcher, extract).fetch(candidate, QUERY);

        assertTrue(result.isVerified());
        assertEquals("tavily-extract", result.fetchedBy());
        assertEquals(URL, result.url());
        assertEquals("candidate snippet", result.snippet());
        assertTrue(result.content().contains("September 29, 2026"));
        assertFalse(result.content().contains("candidate snippet"));
    }

    @Test
    void bothPathsFailingKeepsBothReasons() {
        when(fetcher.fetch(candidate, QUERY, BUDGET)).thenReturn(candidate.failed("HTTP 403"));
        when(fetcher.allowsUrl(URL)).thenReturn(true);
        when(extract.isAvailable()).thenReturn(true);
        when(extract.extract(eq(URL), anyLong())).thenThrow(new IllegalStateException("Tavily Extract 失败: Failed to fetch url"));

        var result = new WebSourceCheckService(fetcher, extract).fetch(candidate, QUERY);

        assertEquals("FAILED", result.fetchStatus());
        assertTrue(result.fetchError().contains("HTTP 403"), result.fetchError());
        assertTrue(result.fetchError().contains("Failed to fetch url"), result.fetchError());
        assertFalse(result.isVerified());
    }

    @Test
    void irrelevantDirectContentIsReplacedByRelevantExtract() {
        var weak = AiSearchService.WebSource.verified("page", URL, "candidate snippet", "",
                "Notifications You must be signed in to change notification settings", "jsoup");
        when(fetcher.fetch(candidate, QUERY, BUDGET)).thenReturn(weak);
        when(fetcher.allowsUrl(URL)).thenReturn(true);
        when(extract.isAvailable()).thenReturn(true);
        when(extract.extract(eq(URL), anyLong())).thenReturn(
                "The product release date was September 29, 2026, according to this report.");

        var result = new WebSourceCheckService(fetcher, extract).fetch(candidate, QUERY);

        assertEquals("tavily-extract", result.fetchedBy());
        assertTrue(result.content().contains("September 29, 2026"));
    }

    @Test
    void irrelevantDirectContentIsKeptWhenExtractIsNoBetterOrFails() {
        var weak = AiSearchService.WebSource.verified("page", URL, "candidate snippet", "",
                "Notifications You must be signed in to change notification settings", "jsoup");
        when(fetcher.fetch(candidate, QUERY, BUDGET)).thenReturn(weak);
        when(fetcher.allowsUrl(URL)).thenReturn(true);
        when(extract.isAvailable()).thenReturn(true);
        when(extract.extract(eq(URL), anyLong()))
                .thenReturn("Another unrelated paragraph that still says nothing about the topic at all.")
                .thenThrow(new IllegalStateException("Tavily Extract 失败: Failed to fetch url"));
        var service = new WebSourceCheckService(fetcher, extract);

        assertSame(weak, service.fetch(candidate, QUERY));
        assertSame(weak, service.fetch(candidate, QUERY));
    }

    @Test
    void fallbackGetsOnlyTheTimeLeftInTheBudget() {
        // 直连耗时 3 秒：后备只能拿到 10 - 3 = 7 秒。
        long[] now = {0};
        when(fetcher.fetch(candidate, QUERY, BUDGET)).thenAnswer(invocation -> {
            now[0] += 3_000_000_000L;
            return candidate.failed("HTTP 403");
        });
        when(fetcher.allowsUrl(URL)).thenReturn(true);
        when(extract.isAvailable()).thenReturn(true);
        when(extract.extract(eq(URL), anyLong())).thenReturn(
                "The product release date was September 29, 2026, according to this report.");

        var result = new WebSourceCheckService(fetcher, List.of(extract), BUDGET, () -> now[0]).fetch(candidate, QUERY);

        assertTrue(result.isVerified());
        verify(extract).extract(URL, 7000L);
    }

    @Test
    void fallbackIsSkippedWhenLessThanMinimumTimeRemains() {
        // 直连耗时 9 秒：只剩 1 秒，低于 2 秒下限，不调用后备。
        long[] now = {0};
        when(fetcher.fetch(candidate, QUERY, BUDGET)).thenAnswer(invocation -> {
            now[0] += 9_000_000_000L;
            return candidate.failed("HTTP 403");
        });
        when(fetcher.allowsUrl(URL)).thenReturn(true);
        when(extract.isAvailable()).thenReturn(true);

        var result = new WebSourceCheckService(fetcher, List.of(extract), BUDGET, () -> now[0]).fetch(candidate, QUERY);

        assertEquals("FAILED", result.fetchStatus());
        assertTrue(result.fetchError().contains("剩余时间不足"), result.fetchError());
        verify(extract, never()).extract(anyString(), anyLong());
    }

    @Test
    void fetchAllChecksPagesAtTheSameTimeAndKeepsOrder() {
        var slowA = new AiSearchService.WebSource("a", "https://example.org/a", "s", "");
        var slowB = new AiSearchService.WebSource("b", "https://example.org/b", "s", "");
        // 每页直连耗时 600 ms；排队要 1200 ms，同时进行约 600 ms。
        when(fetcher.fetch(any(), eq(QUERY), anyLong())).thenAnswer(invocation -> {
            Thread.sleep(600);
            AiSearchService.WebSource page = invocation.getArgument(0);
            return AiSearchService.WebSource.verified(page.title(), page.url(), "s", "",
                    "The product release date is documented on " + page.title(), "jsoup");
        });

        long start = System.nanoTime();
        var results = new WebSourceCheckService(fetcher).fetchAll(List.of(slowA, slowB), QUERY);
        long elapsedMillis = (System.nanoTime() - start) / 1_000_000;

        assertEquals(List.of("https://example.org/a", "https://example.org/b"),
                results.stream().map(AiSearchService.WebSource::url).toList());
        assertTrue(results.stream().allMatch(AiSearchService.WebSource::isVerified));
        assertTrue(elapsedMillis < 1100, "elapsed " + elapsedMillis + " ms");
    }

    @Test
    void fetchAllTurnsExceptionsAndOverrunsIntoFailedPages() {
        var broken = new AiSearchService.WebSource("broken", "https://example.org/broken", "s", "");
        var stuck = new AiSearchService.WebSource("stuck", "https://example.org/stuck", "s", "");
        when(fetcher.fetch(eq(broken), eq(QUERY), anyLong())).thenThrow(new IllegalStateException("boom"));
        when(fetcher.fetch(eq(stuck), eq(QUERY), anyLong())).thenAnswer(invocation -> {
            Thread.sleep(10_000);
            return stuck.failed("never returned in time");
        });
        // 预算 100 ms + 2000 ms 宽限：卡住的页面最多等约 2.1 秒。
        var service = new WebSourceCheckService(fetcher, List.of(), 100, System::nanoTime);

        long start = System.nanoTime();
        var results = service.fetchAll(List.of(broken, stuck), QUERY);
        long elapsedMillis = (System.nanoTime() - start) / 1_000_000;

        assertEquals("FAILED", results.get(0).fetchStatus());
        assertTrue(results.get(0).fetchError().contains("boom"), results.get(0).fetchError());
        assertEquals("FAILED", results.get(1).fetchStatus());
        assertTrue(results.get(1).fetchError().contains("网页核查超过"), results.get(1).fetchError());
        assertTrue(elapsedMillis < 3000, "elapsed " + elapsedMillis + " ms");
        assertTrue(service.fetchAll(List.of(), QUERY).isEmpty());
    }

    @Test
    void nonPublicUrlIsNeverSentToExtract() {
        var direct = candidate.failed("网页域名解析到非公网地址");
        when(fetcher.fetch(candidate, QUERY, BUDGET)).thenReturn(direct);
        when(fetcher.allowsUrl(URL)).thenReturn(false);
        when(extract.isAvailable()).thenReturn(true);

        var result = new WebSourceCheckService(fetcher, extract).fetch(candidate, QUERY);

        assertSame(direct, result);
        verify(extract, never()).extract(anyString(), anyLong());
    }

    @Test
    void disabledExtractKeepsDirectFailure() {
        var direct = candidate.failed("HTTP 403");
        when(fetcher.fetch(candidate, QUERY, BUDGET)).thenReturn(direct);
        when(extract.isAvailable()).thenReturn(false);

        assertSame(direct, new WebSourceCheckService(fetcher, extract).fetch(candidate, QUERY));
        assertSame(direct, new WebSourceCheckService(fetcher).fetch(candidate, QUERY));
        verify(extract, never()).extract(anyString(), anyLong());
    }

    @Test
    void gitHubFeedContentIsNotReplacedByThirdPartyExtractors() {
        // Atom 订阅的摘要不含查询原词时也不是“截断后只剩导航”，不应改用 Tavily/Exa 读 GitHub 的 HTML。
        var direct = AiSearchService.WebSource.verified("Releases", URL, "snippet", "",
                "GitHub 发布订阅：最近 10 个条目，版本号最高的正式版本 v4.2.0", "github-atom");
        when(fetcher.fetch(candidate, QUERY, BUDGET)).thenReturn(direct);
        when(fetcher.allowsUrl(URL)).thenReturn(true);
        when(extract.isAvailable()).thenReturn(true);

        assertSame(direct, new WebSourceCheckService(fetcher, extract).fetch(candidate, QUERY));
        verify(extract, never()).extract(anyString(), anyLong());
    }
}
