package com.dataresearch.agent.Node;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.service.AiSearchService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class WebResearchNodeTest {

    private final AiSearchService searchService = mock(AiSearchService.class);
    private final ConversationEventStore eventStore = mock(ConversationEventStore.class);
    private final OverAllState state = mock(OverAllState.class);
    private final WebResearchNode node = new WebResearchNode(searchService, eventStore);

    @Test
    void providerFragmentIsAvailableWithoutClaimingThePageWasFetched() {
        when(state.value("web_query", "")).thenReturn("query");
        when(state.value("thread_id", "")).thenReturn("thread");
        when(state.value("turn_id", "")).thenReturn("turn");
        when(state.value("web_attempts", 0)).thenReturn(0);
        when(searchService.search("query")).thenReturn(new AiSearchService.AiSearchResult(
                "candidate answer", List.of(new AiSearchService.WebSource(
                        "page", "https://example.org", "unverified snippet", ""))));

        Map<String, Object> updates = node.apply(state);

        assertEquals("OK", updates.get("web_status"));
        assertEquals(1, updates.get("web_attempts"));
    }

    @Test
    void followUpKeepsFirstRoundEvidence() {
        AiSearchService.WebSource first = AiSearchService.WebSource.verified(
                "first", "https://a.test", "a", "", "first fetched passage");
        AiSearchService.WebSource second = AiSearchService.WebSource.verified(
                "second", "https://b.test", "b", "", "second fetched passage");
        prepareSecondSearch(first);
        when(searchService.search("targeted query"))
                .thenReturn(new AiSearchService.AiSearchResult("second answer", List.of(second)));

        Map<String, Object> updates = node.apply(state);

        assertEquals(2, updates.get("web_attempts"));
        assertEquals(List.of(first, second), updates.get("web_evidence"));
        assertEquals("OK", updates.get("web_status"));
        assertTrue(String.valueOf(updates.get("web_answer")).contains("first answer"));
        assertTrue(String.valueOf(updates.get("web_answer")).contains("second answer"));
    }

    @Test
    void followUpSkipsUrlsAlreadyFoundAndKeepsTheCheckedCopy() {
        AiSearchService.WebSource checked = AiSearchService.WebSource.verified(
                "first", "https://a.test", "a", "", "first fetched passage");
        // 补搜返回的是同一页面的另一种写法（末尾斜杠、锚点）,也要识别为已有。
        AiSearchService.WebSource sameUrlAgain = new AiSearchService.WebSource(
                "first again", "https://a.test/#section", "unverified snippet", "");
        AiSearchService.WebSource fresh = new AiSearchService.WebSource(
                "new", "https://c.test", "new snippet", "");
        prepareSecondSearch(checked);
        when(searchService.search("targeted query")).thenReturn(new AiSearchService.AiSearchResult(
                "second answer", List.of(sameUrlAgain, fresh)));

        Map<String, Object> updates = node.apply(state);

        assertEquals(List.of(checked, fresh), updates.get("web_evidence"));
    }

    @Test
    void dedupRecognizesUrlsStoredAsPlainMaps() {
        // 经过 checkpoint 后,状态里的来源可能是 Map 而不是 WebSource。
        Map<String, Object> storedAsMap = Map.of("title", "first", "url", "https://a.test",
                "snippet", "a", "fetchStatus", "NOT_FETCHED");
        when(state.value("web_query", "")).thenReturn("targeted query");
        when(state.value("thread_id", "")).thenReturn("thread");
        when(state.value("turn_id", "")).thenReturn("turn");
        when(state.value("web_attempts", 0)).thenReturn(1);
        when(state.value("web_evidence", List.of())).thenReturn(List.of(storedAsMap));
        when(state.value("web_answer", "")).thenReturn("");
        when(state.value("web_status", "NOT_USED")).thenReturn("CANDIDATES");
        when(searchService.search("targeted query")).thenReturn(new AiSearchService.AiSearchResult(
                "", List.of(new AiSearchService.WebSource("dup", "https://a.test", "s", ""))));

        Map<String, Object> updates = node.apply(state);

        assertEquals(List.of(storedAsMap), updates.get("web_evidence"));
    }

    @Test
    void failedFollowUpDoesNotDiscardFirstRoundEvidence() {
        AiSearchService.WebSource first = AiSearchService.WebSource.verified(
                "first", "https://a.test", "a", "", "first fetched passage");
        prepareSecondSearch(first);
        when(searchService.search("targeted query")).thenThrow(new IllegalStateException("provider failed"));

        Map<String, Object> updates = node.apply(state);

        assertEquals(2, updates.get("web_attempts"));
        assertEquals(List.of(first), updates.get("web_evidence"));
        assertEquals("first answer", updates.get("web_answer"));
        assertEquals("PARTIAL", updates.get("web_status"));
    }

    @Test
    void rejectsThirdSearchBeforeCallingProvider() {
        when(state.value("web_query", "")).thenReturn("targeted query");
        when(state.value("thread_id", "")).thenReturn("thread");
        when(state.value("turn_id", "")).thenReturn("turn");
        when(state.value("web_attempts", 0)).thenReturn(2);

        assertThrows(IllegalStateException.class, () -> node.apply(state));
        verifyNoInteractions(searchService);
    }

    private void prepareSecondSearch(AiSearchService.WebSource first) {
        when(state.value("web_query", "")).thenReturn("targeted query");
        when(state.value("thread_id", "")).thenReturn("thread");
        when(state.value("turn_id", "")).thenReturn("turn");
        when(state.value("web_attempts", 0)).thenReturn(1);
        when(state.value("web_evidence", List.of())).thenReturn(List.of(first));
        when(state.value("web_answer", "")).thenReturn("first answer");
        when(state.value("web_status", "NOT_USED")).thenReturn("OK");
    }
}
