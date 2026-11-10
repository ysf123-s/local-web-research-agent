package com.dataresearch.agent.Node;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.service.HybridRetrievalService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class LocalRetrievalNodeTest {

    private final HybridRetrievalService retrievalService = mock(HybridRetrievalService.class);
    private final ConversationEventStore eventStore = mock(ConversationEventStore.class);
    private final OverAllState state = mock(OverAllState.class);
    private final LocalRetrievalNode node = new LocalRetrievalNode(retrievalService, eventStore);

    @BeforeEach
    void prepareState() {
        when(state.value("search_query", "")).thenReturn("query");
        when(state.value("thread_id", "")).thenReturn("thread");
        when(state.value("turn_id", "")).thenReturn("turn");
        when(state.value("tool_call_count", 0)).thenReturn(0);
    }

    @Test
    void successfulRetrievalRecordsCallAndResultWithSameCallId() {
        List<HybridRetrievalService.RetrievalHit> hits = List.of(new HybridRetrievalService.RetrievalHit(
                "doc.md:parent:0:child:0", "text", "doc.md:parent:0", "Title", "text",
                Map.of(), 0.5, List.of("DENSE")));
        when(retrievalService.search("query")).thenReturn(new HybridRetrievalService.RetrievalResult(hits, Map.of()));

        Map<String, Object> updates = node.apply(state);

        ArgumentCaptor<String> callId = ArgumentCaptor.forClass(String.class);
        verify(eventStore).appendToolCall(eq("thread"), eq("turn"), callId.capture(),
                eq("local_hybrid_retrieval"), eq(Map.of("query", "query")));
        verify(eventStore).appendToolResult("thread", "turn", callId.getValue(), true, hits);
        assertEquals(hits, updates.get("retrieval_hits"));
        assertEquals("RUNNING", updates.get("execution_status"));
        assertEquals(1, updates.get("tool_call_count"));
    }

    @Test
    void failedRetrievalRecordsFailureAndReturnsPartial() {
        when(retrievalService.search("query")).thenThrow(new IllegalStateException("db down"));

        Map<String, Object> updates = node.apply(state);

        ArgumentCaptor<String> callId = ArgumentCaptor.forClass(String.class);
        verify(eventStore).appendToolCall(eq("thread"), eq("turn"), callId.capture(),
                anyString(), eq(Map.of("query", "query")));
        verify(eventStore).appendToolResult("thread", "turn", callId.getValue(), false,
                Map.of("error", "db down"));
        assertEquals("PARTIAL", updates.get("execution_status"));
        assertEquals("db down", updates.get("execution_error"));
        assertEquals(List.of(), updates.get("retrieval_hits"));
        assertEquals(1, updates.get("tool_call_count"));
    }

    @Test
    void missingThreadIdFailsBeforeCallingTool() {
        when(state.value("thread_id", "")).thenReturn("");

        assertThrows(IllegalStateException.class, () -> node.apply(state));

        verifyNoInteractions(retrievalService, eventStore);
    }
}
