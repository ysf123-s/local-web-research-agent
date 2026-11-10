package com.dataresearch.agent.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UrlKeysTest {

    @Test
    void trivialSpellingDifferencesShareOneKey() {
        String base = "https://java2ai.com/docs/graph";
        assertEquals(UrlKeys.key(base), UrlKeys.key("https://java2ai.com/docs/graph/"));
        assertEquals(UrlKeys.key(base), UrlKeys.key("HTTPS://Java2AI.com/docs/graph#intro"));
        assertEquals(UrlKeys.key(base), UrlKeys.key("https://java2ai.com:443/docs/graph"));
        assertEquals(UrlKeys.key(base), UrlKeys.key("  https://java2ai.com/docs/graph//  "));
        assertTrue(UrlKeys.same("http://example.org:80/a", "http://example.org/a/"));
    }

    @Test
    void differentPagesKeepDifferentKeys() {
        // 查询参数常常决定内容,路径大小写在很多服务器上也有区别,都不合并。
        assertFalse(UrlKeys.same("https://example.org/a?page=1", "https://example.org/a?page=2"));
        assertFalse(UrlKeys.same("https://example.org/Docs", "https://example.org/docs"));
        assertFalse(UrlKeys.same("https://java2ai.com/en/docs/graph", "https://java2ai.com/docs/graph"));
        assertFalse(UrlKeys.same("http://example.org/a", "https://example.org/a"));
        assertFalse(UrlKeys.same("", ""));
        assertEquals("", UrlKeys.key(null));
    }

    @Test
    void unparseableUrlStillDropsFragmentAndTrailingSlash() {
        assertEquals("not a url", UrlKeys.key("not a url/#x"));
    }

    @Test
    void selectCandidatesMatchesRequestedUrlBySpellingAndKeepsCandidateUrl() {
        var candidate = new AiSearchService.WebSource("t", "https://java2ai.com/docs/graph/", "s", "");
        var other = new AiSearchService.WebSource("t", "https://java2ai.com/docs/graph", "s", "");
        var service = new WebSourceCheckService(new WebPageFetcher(100, 2048));

        var selected = service.selectCandidates(List.of(candidate, other),
                List.of("https://java2ai.com/docs/graph", "https://java2ai.com/docs/graph#top"));

        assertEquals(1, selected.size());
        assertEquals("https://java2ai.com/docs/graph/", selected.get(0).url());
    }
}
