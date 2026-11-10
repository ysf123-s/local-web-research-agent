package com.dataresearch.agent.Node;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.service.AiSearchService;
import com.dataresearch.agent.service.WebPageFetcher;
import com.dataresearch.agent.service.WebSourceCheckService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WebSourceCheckNodeTest {

    @Test
    void fetchesOnlyUrlsSelectedByEvidenceGate() {
        ConversationEventStore events = mock(ConversationEventStore.class);
        OverAllState state = mock(OverAllState.class);
        var requested = new AiSearchService.WebSource(
                "requested", "http://127.0.0.1/requested", "candidate", "");
        var ignored = new AiSearchService.WebSource(
                "ignored", "http://127.0.0.1/ignored", "candidate", "");
        when(state.value("source_check_attempts", 0)).thenReturn(0);
        when(state.value("web_evidence", List.of())).thenReturn(List.of(requested, ignored));
        when(state.value("source_check_urls", List.of())).thenReturn(List.of(requested.url()));
        when(state.value("web_query", "")).thenReturn("requested fact");
        when(state.value("thread_id", "")).thenReturn("thread");
        when(state.value("turn_id", "")).thenReturn("turn");
        when(state.value("web_source_check_count", 0)).thenReturn(0);
        when(state.value("tool_call_count", 0)).thenReturn(0);

        var node = new WebSourceCheckNode(
                new WebSourceCheckService(new WebPageFetcher(100, 2048)),
                events,
                new ObjectMapper());

        Map<String, Object> updates = node.apply(state);
        @SuppressWarnings("unchecked")
        List<AiSearchService.WebSource> sources =
                (List<AiSearchService.WebSource>) updates.get("web_evidence");

        assertEquals("FAILED", sources.get(0).fetchStatus());
        assertEquals("NOT_FETCHED", sources.get(1).fetchStatus());
        assertEquals(1, updates.get("web_source_check_count"));
        verify(events).appendToolCall(
                org.mockito.ArgumentMatchers.eq("thread"),
                org.mockito.ArgumentMatchers.eq("turn"),
                org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.eq("web_source_check"),
                org.mockito.ArgumentMatchers.anyMap());
    }

    @Test
    void failedFirstPageConsumesBudgetAndSecondRoundCannotFetchTwoMorePages() {
        var first = new AiSearchService.WebSource("first", "https://example.org/first", "candidate", "")
                .failed("HTTP 403");
        var second = new AiSearchService.WebSource("second", "https://example.org/second", "candidate", "");
        var third = new AiSearchService.WebSource("third", "https://example.org/third", "candidate", "");
        var fetcher = mock(WebPageFetcher.class);
        when(fetcher.fetch(eq(second), anyString(), anyLong())).thenReturn(second.failed("HTTP 403"));
        var events = mock(ConversationEventStore.class);
        var node = new WebSourceCheckNode(new WebSourceCheckService(fetcher), events, new ObjectMapper());
        Map<String, Object> values = new HashMap<>(Map.of(
                "source_check_attempts", 1, "web_source_check_count", 1, "tool_call_count", 2,
                "web_evidence", List.of(first, second, third),
                "source_check_urls", List.of(first.url(), second.url(), third.url()),
                "web_query", "requested fact", "thread_id", "thread", "turn_id", "turn"));

        var updates = node.apply(new OverAllState(values));

        assertEquals(2, updates.get("web_source_check_count"));
        assertEquals(2, updates.get("source_check_attempts"));
        assertEquals(3, updates.get("tool_call_count"));
        assertEquals("PARTIAL", updates.get("web_source_check_status"));
        var sources = (List<?>) updates.get("web_evidence");
        assertEquals("FAILED", ((AiSearchService.WebSource) sources.get(1)).fetchStatus());
        assertEquals("NOT_FETCHED", ((AiSearchService.WebSource) sources.get(2)).fetchStatus());
        values.putAll(updates);
        assertThrows(IllegalStateException.class, () -> node.apply(new OverAllState(values)));
        verify(fetcher, never()).fetch(eq(first), anyString(), anyLong());
        verify(fetcher, times(1)).fetch(eq(second), anyString(), anyLong());
        verify(fetcher, never()).fetch(eq(third), anyString(), anyLong());
    }
}
