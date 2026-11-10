package com.dataresearch.agent.service;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ResearchTaskEvidenceCheckTest {

    private final ResearchTaskEvidenceCheck check = new ResearchTaskEvidenceCheck();
    private final HybridRetrievalService.RetrievalHit local = new HybridRetrievalService.RetrievalHit(
            "hit", "local passage", "parent", "title", "parent text",
            Map.of(), 1.0, List.of("DENSE"));
    private final AiSearchService.WebSource web =
            AiSearchService.WebSource.verified("article", "https://example.org/article",
                    "search snippet", "", "article excerpt from fetched page");

    @Test
    void emptyLocalResultsAreInsufficientEvenWhenToolSucceeded() {
        var result = check.assess("LOCAL_DATA", "SUCCEEDED", List.of(), List.of());
        assertEquals("INSUFFICIENT", result.status());
    }

    @Test
    void webCitationWithoutExcerptIsNotEvidence() {
        var urlOnly = new AiSearchService.WebSource("article", "https://example.org/article", "", "");
        var result = check.assess("WEB", "SUCCEEDED", List.of(), List.of(urlOnly));
        assertEquals("INSUFFICIENT", result.status());
    }

    @Test
    void linkedSearchFragmentIsAvailableForSemanticEvaluationWithoutFetchingPage() {
        var snippetOnly = new AiSearchService.WebSource(
                "article", "https://example.org/article", "search API claims this is true", "");
        assertEquals("PRESENT", check.assess("WEB", "SUCCEEDED",
                List.of(), List.of(snippetOnly)).status());
    }

    @Test
    void bothRouteNeedsBothKindsOfEvidence() {
        assertEquals("INSUFFICIENT", check.assess("BOTH", "SUCCEEDED", List.of(local), List.of()).status());
        assertEquals("INSUFFICIENT", check.assess("BOTH", "PARTIAL", List.of(local), List.of()).status());
        assertEquals("PRESENT", check.assess("BOTH", "SUCCEEDED", List.of(local), List.of(web)).status());
    }

    @Test
    void failedToolDoesNotClaimEvidenceWasChecked() {
        assertEquals("NOT_EVALUATED", check.assess("WEB", "FAILED", List.of(), List.of(web)).status());
    }
}
