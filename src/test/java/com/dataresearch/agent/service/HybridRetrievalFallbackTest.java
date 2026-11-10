package com.dataresearch.agent.service;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.StateGraph;
import com.dataresearch.agent.Node.LocalRetrievalNode;
import com.dataresearch.agent.Node.ResearchPlanNode.ResearchTask;
import com.dataresearch.agent.Node.ResearchTaskSchedulerNode;
import com.dataresearch.agent.context.ConversationEventStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 为检索通道注入受控故障，验证生产环境的混合检索、调用方和证据处理逻辑。 */
class HybridRetrievalFallbackTest {
    private final VectorDocumentService dense = mock(VectorDocumentService.class);
    private final KeywordDocumentService keyword = mock(KeywordDocumentService.class);
    private final ConversationEventStore events = mock(ConversationEventStore.class);
    private final ObjectMapper mapper = new ObjectMapper();
    private final HybridRetrievalService hybrid = new HybridRetrievalService(dense, keyword, 8, 8, 6);
    private final VectorDocumentService.SearchHit hit = hit("guide", "The connection limit is 24.");

    @Test
    void denseFailureKeepsKeywordEvidenceAndRecordsItsCause() {
        when(dense.search("query", 8)).thenThrow(new IllegalStateException("embedding unavailable"));
        when(keyword.search("query", 8)).thenReturn(List.of(hit));

        Map<String, Object> updates = localNode();

        assertDegradedHit(updates, "KEYWORD", "DENSE", "embedding unavailable");
        verify(dense).search("query", 8);
        verify(keyword).search("query", 8);
    }

    @Test
    void keywordFailureKeepsAlreadyRetrievedDenseEvidence() {
        when(dense.search("query", 8)).thenReturn(List.of(hit));
        when(keyword.search("query", 8)).thenThrow(new IllegalStateException("keyword query unavailable"));

        assertDegradedHit(localNode(), "DENSE", "KEYWORD", "keyword query unavailable");
        verify(dense).search("query", 8);
        verify(keyword).search("query", 8);
    }

    @Test
    void bothChannelFailuresAreRecordedWithoutInventingEvidence() {
        when(dense.search("query", 8)).thenThrow(new IllegalStateException("embedding unavailable"));
        when(keyword.search("query", 8)).thenThrow(new IllegalStateException("keyword query unavailable"));

        Map<String, Object> updates = localNode();

        assertEquals(List.of(), updates.get("retrieval_hits"));
        assertEquals("PARTIAL", updates.get("execution_status"));
        assertTrue(updates.get("execution_error").toString().contains("embedding unavailable"));
        assertTrue(updates.get("execution_error").toString().contains("keyword query unavailable"));
        verify(keyword).search("query", 8);
        verify(events).appendToolResult(eq("thread"), eq("turn"), anyString(), eq(false),
                eq(Map.of("error", updates.get("execution_error"))));
    }

    @Test
    void successfulEmptyFallbackRemainsInsufficientAndObservable() {
        when(dense.search("query", 8)).thenThrow(new IllegalStateException("embedding unavailable"));
        when(keyword.search("query", 8)).thenReturn(List.of());

        Map<String, Object> updates = localNode();

        assertEquals(List.of(), updates.get("retrieval_hits"));
        assertEquals("PARTIAL", updates.get("execution_status"));
        assertTrue(updates.get("execution_error").toString().contains("DENSE"));
        assertEquals("INSUFFICIENT", new ResearchTaskEvidenceCheck()
                .assess("LOCAL_DATA", "PARTIAL", List.of(), List.of()).status());
        Map<?, ?> recorded = successfulToolResult();
        assertEquals(List.of(), recorded.get("hits"));
        assertEquals(Map.of("DENSE", "embedding unavailable"), recorded.get("channelErrors"));
    }

    @Test
    void healthyChannelsKeepFusionRankingAndResultLimit() {
        VectorDocumentService.SearchHit other = hit("other", "Another fact.");
        when(dense.search("query", 8)).thenReturn(List.of(other, hit));
        when(keyword.search("query", 8)).thenReturn(List.of(hit));
        HybridRetrievalService limited = new HybridRetrievalService(dense, keyword, 8, 8, 1);

        Map<String, Object> updates = new LocalRetrievalNode(limited, events).apply(state());

        var hits = readHits(updates);
        assertEquals(1, hits.size());
        assertEquals(hit.id(), hits.get(0).id());
        assertEquals(List.of("DENSE", "KEYWORD"), hits.get(0).matchTypes());
        assertEquals(1.0 / 62 + 1.0 / 61, hits.get(0).fusionScore(), 1e-12);
        assertEquals("RUNNING", updates.get("execution_status"));
        assertFalse(updates.containsKey("execution_error"));
        verify(events).appendToolResult(eq("thread"), eq("turn"), anyString(), eq(true),
                eq(updates.get("retrieval_hits")));
    }

    @Test
    void healthyEmptyChannelsRemainASuccessfulEmptyLookup() {
        when(dense.search("query", 8)).thenReturn(List.of());
        when(keyword.search("query", 8)).thenReturn(List.of());

        Map<String, Object> updates = localNode();

        assertEquals("RUNNING", updates.get("execution_status"));
        assertEquals(List.of(), updates.get("retrieval_hits"));
        assertFalse(updates.containsKey("execution_error"));
    }

    @Test
    void invalidQueryDoesNotCallEitherChannel() {
        assertThrows(IllegalArgumentException.class, () -> hybrid.search(" "));
        verifyNoInteractions(dense, keyword);
    }

    @Test
    void interruptedLookupDoesNotContinueWithAnotherChannel() {
        when(dense.search("query", 8)).thenAnswer(invocation -> {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("lookup interrupted");
        });
        try {
            assertThrows(IllegalStateException.class, () -> hybrid.search("query"));
            assertTrue(Thread.currentThread().isInterrupted());
            verifyNoInteractions(keyword);
        }
        finally {
            Thread.interrupted();
        }
    }

    @Test
    void previouslyInterruptedLookupDoesNotStartEitherChannel() {
        Thread.currentThread().interrupt();
        try {
            assertThrows(IllegalStateException.class, () -> hybrid.search("query"));
            assertTrue(Thread.currentThread().isInterrupted());
            verifyNoInteractions(dense, keyword);
        }
        finally {
            Thread.interrupted();
        }
    }

    @Test
    void cancellationIsPropagatedWithoutTryingAnotherChannel() {
        var cancellation = new CancellationException("cancelled");
        when(dense.search("query", 8)).thenThrow(cancellation);

        assertEquals(cancellation, assertThrows(CancellationException.class, () -> hybrid.search("query")));
        verifyNoInteractions(keyword);
    }

    @Test
    void interruptionAfterDenseSuccessDoesNotStartKeywordChannel() {
        when(dense.search("query", 8)).thenAnswer(invocation -> {
            Thread.currentThread().interrupt();
            return List.of(hit);
        });
        try {
            assertThrows(IllegalStateException.class, () -> hybrid.search("query"));
            assertTrue(Thread.currentThread().isInterrupted());
            verifyNoInteractions(keyword);
        }
        finally {
            Thread.interrupted();
        }
    }

    @ParameterizedTest
    @CsvSource({"LOCAL_DATA,DENSE", "BOTH,DENSE", "LOCAL_DATA,KEYWORD", "BOTH,KEYWORD"})
    void deepTaskRetainsFallbackEvidenceErrorsAndCountsThroughCheckpoint(String source, String failedChannel)
            throws Exception {
        if (failedChannel.equals("DENSE")) {
            when(dense.search("query", 8)).thenThrow(new IllegalStateException("channel unavailable"));
            when(keyword.search("query", 8)).thenReturn(List.of(hit));
        }
        else {
            when(dense.search("query", 8)).thenReturn(List.of(hit));
            when(keyword.search("query", 8)).thenThrow(new IllegalStateException("channel unavailable"));
        }
        AiSearchService web = webSearch();
        var task = new ResearchTask("T1", "query", source, List.of(), "find a readable fact");
        try (SchedulerResource resource = scheduler(web)) {
            var node = new ResearchTaskSchedulerNode(resource.scheduler, mapper);
            Map<String, Object> updates = node.apply(new OverAllState(Map.of(
                    "research_tasks", List.of(task), "thread_id", "thread", "turn_id", "turn")));
            Map<String, Object> restored = StateGraph.DEFAULT_JACKSON_SERIALIZER.dataFromBytes(
                    StateGraph.DEFAULT_JACKSON_SERIALIZER.dataToBytes(updates));
            var finding = mapper.convertValue(((List<?>) restored.get("research_findings")).get(0),
                    ResearchTaskScheduler.ResearchFinding.class);
            assertEquals("PARTIAL", finding.status());
            assertEquals("SUPPORTED", finding.evidenceStatus());
            assertEquals(List.of(failedChannel.equals("DENSE") ? "KEYWORD" : "DENSE"),
                    finding.localEvidence().get(0).matchTypes());
            assertTrue(finding.error().contains(failedChannel) && finding.error().contains("channel unavailable"));
            assertEquals("PARTIAL", restored.get("execution_status"));
            assertEquals(1, restored.get("research_tasks_supported"));
            assertEquals(source.equals("BOTH") ? 2 : 1, restored.get("tool_call_count"));
            assertEquals(source.equals("BOTH") ? 1 : 0, finding.webCallCount());
            assertEquals(1, finding.localCallCount());
            assertEquals(1, ((List<?>) restored.get("retrieval_hits")).size());
            verify(keyword).search("query", 8);
            verify(events).appendToolResult(eq("thread"), eq("turn"), anyString(), eq(true),
                    eq(Map.of("hits", finding.localEvidence(),
                            "channelErrors", Map.of(failedChannel, "channel unavailable"))));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void fallbackWithoutEvidenceDoesNotUnlockDependentTask(boolean bothFailed) {
        when(dense.search("query", 8)).thenThrow(new IllegalStateException("embedding unavailable"));
        if (bothFailed) {
            when(keyword.search("query", 8)).thenThrow(new IllegalStateException("keyword unavailable"));
        }
        else {
            when(keyword.search("query", 8)).thenReturn(List.of());
        }
        var web = webSearch();
        var evaluator = supportedEvaluator();
        var builder = mock(ResearchTaskQueryBuilder.class);
        var scheduler = new ResearchTaskScheduler(hybrid, web, builder, events, evaluator, 2, 0, 12);
        try {
            var findings = scheduler.execute(List.of(
                    new ResearchTask("T1", "query", "LOCAL_DATA", List.of(), "find fact"),
                    new ResearchTask("T2", "dependent", "WEB", List.of("T1"), "verify fact")),
                    "thread", "turn");
            assertEquals(bothFailed ? "FAILED" : "PARTIAL", findings.get(0).status());
            assertEquals(bothFailed ? "NOT_EVALUATED" : "INSUFFICIENT", findings.get(0).evidenceStatus());
            assertTrue(findings.get(0).error().contains("embedding unavailable"));
            assertEquals("SKIPPED", findings.get(1).status());
            verifyNoInteractions(evaluator, builder);
            verify(web, org.mockito.Mockito.never()).search(anyString());
        }
        finally {
            scheduler.shutdown();
        }
    }

    @Test
    void supportedFallbackTaskCanUnlockItsDependentTask() {
        when(dense.search("query", 8)).thenThrow(new IllegalStateException("embedding unavailable"));
        when(keyword.search("query", 8)).thenReturn(List.of(hit));
        var queryBuilder = mock(ResearchTaskQueryBuilder.class);
        when(queryBuilder.build(org.mockito.ArgumentMatchers.any(), anyList(), anyString(), anyString()))
                .thenReturn("dependent query");
        var scheduler = new ResearchTaskScheduler(hybrid, webSearch(), queryBuilder, events,
                supportedEvaluator(), 2, 0, 12);
        try {
            var findings = scheduler.execute(List.of(
                    new ResearchTask("T1", "query", "LOCAL_DATA", List.of(), "find fact"),
                    new ResearchTask("T2", "dependent", "WEB", List.of("T1"), "verify fact")),
                    "thread", "turn");
            assertEquals("PARTIAL", findings.get(0).status());
            assertEquals("SUPPORTED", findings.get(0).evidenceStatus());
            assertEquals("SUCCEEDED", findings.get(1).status());
            assertEquals("SUPPORTED", findings.get(1).evidenceStatus());
            verify(queryBuilder).build(eq(new ResearchTask("T2", "dependent", "WEB", List.of("T1"), "verify fact")),
                    eq(List.of(findings.get(0))), eq("thread"), eq("turn"));
            verify(keyword, times(1)).search("query", 8);
        }
        finally {
            scheduler.shutdown();
        }
    }

    private Map<String, Object> localNode() {
        return new LocalRetrievalNode(hybrid, events).apply(state());
    }

    private OverAllState state() {
        return new OverAllState(Map.of("search_query", "query", "thread_id", "thread",
                "turn_id", "turn", "tool_call_count", 0));
    }

    private List<HybridRetrievalService.RetrievalHit> readHits(Map<String, Object> updates) {
        return ((List<?>) updates.get("retrieval_hits")).stream()
                .map(value -> mapper.convertValue(value, HybridRetrievalService.RetrievalHit.class)).toList();
    }

    private void assertDegradedHit(Map<String, Object> updates, String successful, String failed, String error) {
        assertEquals("PARTIAL", updates.get("execution_status"));
        assertEquals(1, updates.get("tool_call_count"));
        var hits = readHits(updates);
        assertEquals(1, hits.size());
        assertEquals(hit.id(), hits.get(0).id());
        assertEquals(List.of(successful), hits.get(0).matchTypes());
        assertTrue(updates.get("execution_error").toString().contains(failed));
        Map<?, ?> recorded = successfulToolResult();
        assertEquals(updates.get("retrieval_hits"), recorded.get("hits"));
        assertEquals(Map.of(failed, error), recorded.get("channelErrors"));
    }

    private Map<?, ?> successfulToolResult() {
        ArgumentCaptor<Object> result = ArgumentCaptor.forClass(Object.class);
        verify(events).appendToolResult(eq("thread"), eq("turn"), anyString(), eq(true), result.capture());
        return (Map<?, ?>) result.getValue();
    }

    private VectorDocumentService.SearchHit hit(String parent, String text) {
        return new VectorDocumentService.SearchHit(parent + ":child:0", text, parent,
                "title", text, Map.of("sourceId", parent), 0.9);
    }

    private AiSearchService webSearch() {
        var web = mock(AiSearchService.class);
        when(web.search(anyString())).thenReturn(new AiSearchService.AiSearchResult("", List.of(
                AiSearchService.WebSource.verified("official", "https://example.org/fact", "snippet", "",
                        "The connection limit is 24."))));
        return web;
    }

    private ResearchTaskEvidenceEvaluator supportedEvaluator() {
        var evaluator = mock(ResearchTaskEvidenceEvaluator.class);
        when(evaluator.evaluate(anyList(), anyString(), anyString())).thenAnswer(invocation -> {
            Map<String, ResearchTaskEvidenceEvaluator.Evaluation> result = new LinkedHashMap<>();
            List<ResearchTaskScheduler.ResearchFinding> findings = invocation.getArgument(0);
            for (var finding : findings) {
                result.put(finding.taskId(), new ResearchTaskEvidenceEvaluator.Evaluation(
                        finding.taskId(), "SUPPORTED", "fixture evidence supports the fact", ""));
            }
            return result;
        });
        return evaluator;
    }

    private SchedulerResource scheduler(AiSearchService web) {
        return new SchedulerResource(new ResearchTaskScheduler(hybrid, web, mock(ResearchTaskQueryBuilder.class),
                events, supportedEvaluator(), 2, 0, 12));
    }

    private record SchedulerResource(ResearchTaskScheduler scheduler) implements AutoCloseable {
        @Override
        public void close() {
            scheduler.shutdown();
        }
    }
}
