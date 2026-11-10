package com.dataresearch.agent.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EvidenceProjectionTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void supportedTaskProjectionKeepsEvidenceIdsWithoutCopyingBodies() {
        var shared = new AiSearchService.WebSource("official", "https://example.org/page", "web body", "");
        var urlOnly = new AiSearchService.WebSource("candidate", "https://example.org/link", "", "");
        var local = new HybridRetrievalService.RetrievalHit("L1", "local body", "parent", "title",
                "parent body", Map.of(), 1.0, List.of("DENSE"));
        var finding = new ResearchTaskScheduler.ResearchFinding("T1", "question", "BOTH", List.of(),
                "criteria", "SUCCEEDED", "SUPPORTED", "", List.of(local, local),
                "generated answer", List.of(shared, shared, urlOnly), "");

        // 使用 JSON 数据，与从图保存点恢复后的数据形式一致。
        var checkpoint = mapper.convertValue(List.of(finding), List.class);
        var projected = EvidenceProjection.supportedFindings(checkpoint, mapper);
        assertEquals(List.of("L1"), projected.get(0).get("localEvidenceIds"));
        assertEquals(List.of(shared.evidenceId()), projected.get(0).get("webEvidenceIds"));
        assertEquals("question", projected.get(0).get("question"));
        assertEquals("criteria", projected.get(0).get("successCriteria"));
        assertFalse(projected.toString().contains("web body"));
        assertFalse(projected.toString().contains("local body"));
        assertFalse(projected.toString().contains("parent body"));
        assertFalse(projected.toString().contains("generated answer"));
        assertEquals(3, finding.webEvidence().size());
        assertEquals(2, finding.localEvidence().size());
    }

    @Test
    void deduplicatesWebBodiesByEvidenceIdAndPreservesDifferentPassagesAtTheSameUrl() {
        var first = new AiSearchService.WebSource("official", "https://example.org/page", "first passage", "");
        var second = new AiSearchService.WebSource("official", first.url(), "second passage", "");
        var urlOnly = new AiSearchService.WebSource("candidate", "https://example.org/link", "", "");
        var sources = List.of(first, first, second, urlOnly, urlOnly);

        var citable = EvidenceProjection.citableWeb(sources, mapper);
        assertEquals(List.of(first.evidenceId(), second.evidenceId()), citable.stream()
                .map(source -> source.get("evidenceId")).toList());
        var candidates = EvidenceProjection.candidateWeb(sources, mapper);
        assertEquals(3, candidates.size());
        assertEquals("first passage", candidates.get(0).get("content"));
        assertEquals("second passage", candidates.get(1).get("content"));
        assertEquals(urlOnly.url(), candidates.get(2).get("url"));
        assertEquals("", candidates.get(2).get("content"));
    }

    @Test
    void exposesLinkedApiAndFetchedContentWithTheirOriginsButExcludesUrlOnlySources() {
        var verified = AiSearchService.WebSource.verified("official", "https://example.org/page",
                "candidate summary", "", "official page states the date");
        var failed = new AiSearchService.WebSource("other", "https://example.org/missing",
                "unverified claim", "").failed("timeout");

        var urlOnly = new AiSearchService.WebSource("link", "https://example.org/link", "", "");
        var projected = EvidenceProjection.citableWeb(List.of(failed, verified, urlOnly), mapper);

        assertEquals(2, projected.size());
        assertEquals(failed.evidenceId(), projected.get(0).get("evidenceId"));
        assertEquals(failed.snippet(), projected.get(0).get("content"));
        assertEquals("SEARCH_API_FRAGMENT", projected.get(0).get("evidenceOrigin"));
        assertEquals("FAILED", projected.get(0).get("fetchStatus"));
        assertEquals(verified.evidenceId(), projected.get(1).get("evidenceId"));
        assertEquals("official page states the date", projected.get(1).get("content"));
        assertEquals("PAGE_CONTENT", projected.get(1).get("evidenceOrigin"));
        assertFalse(projected.get(0).containsKey("snippet"));
    }

    @Test
    void unresolvedTaskDoesNotExposeUnverifiedSearchCandidate() {
        var candidate = new AiSearchService.WebSource("page", "https://example.org",
                "unverified claim", "");
        var finding = new ResearchTaskScheduler.ResearchFinding("T1", "question", "WEB", List.of(),
                "criteria", "SUCCEEDED", "INSUFFICIENT", "page fetch failed", List.of(),
                "candidate answer", List.of(candidate), "timeout");

        var projected = EvidenceProjection.unresolvedFindings(List.of(finding), mapper);

        assertTrue(projected.get(0).get("evidenceGap").contains("page fetch failed"));
        assertFalse(projected.toString().contains("unverified claim"));
        assertFalse(projected.toString().contains("candidate answer"));
    }
}
