package com.dataresearch.agent.service;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.dataresearch.agent.Node.EvidenceGateNode;
import com.dataresearch.agent.Node.FinalAnswerNode;
import com.dataresearch.agent.Node.WebResearchNode;
import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.context.WorkingContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.dataresearch.agent.support.ChatResponses.of;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SearchApiEvidenceFlowTest {

    @Test
    void apiFragmentIdIsStableAcrossCheckpointJsonAndChangesWithItsText() throws Exception {
        var source = new AiSearchService.WebSource("release", "https://example.org/release",
                "Release date: September 29, 2026.", "");
        var mapper = new ObjectMapper();
        var restored = mapper.readValue(mapper.writeValueAsString(source), AiSearchService.WebSource.class);
        assertTrue(source.hasEvidence());
        assertFalse(source.isVerified());
        assertEquals(source.evidenceId(), restored.evidenceId());
        assertEquals(source.evidenceText(), restored.evidenceText());
        assertNotEquals(source.evidenceId(), new AiSearchService.WebSource(source.title(), source.url(),
                "Release date: September 30, 2026.", "").evidenceId());
        assertFalse(new AiSearchService.WebSource("link", source.url(), "", "").hasEvidence());
        assertFalse(new AiSearchService.WebSource("unlinked", "", source.snippet(), "").hasEvidence());
    }

    @Test
    @SuppressWarnings("unchecked")
    void sufficientApiFragmentFlowsFromSearchToCitedAnswerWithoutFetchingPage() throws Exception {
        var fragment = new AiSearchService.WebSource("release notes", "https://example.org/release",
                "The product release date was September 29, 2026.", "");
        var search = mock(AiSearchService.class);
        var events = mock(ConversationEventStore.class);
        when(events.saveFinalAnswer(anyString(), anyString(), anyLong(), any())).thenAnswer(invocation -> invocation.getArgument(3));
        when(search.search("product release date")).thenReturn(
                new AiSearchService.AiSearchResult("unverified generated answer", List.of(fragment)));
        Map<String, Object> values = new HashMap<>(Map.of(
                "route", "WEB", "input", "What is the product release date?",
                "search_query", "product release date", "web_query", "product release date",
                "thread_id", "thread", "turn_id", "turn",
                "current_user_event_id", "7"));
        values.putAll(new WebResearchNode(search, events).apply(new OverAllState(values)));
        var gateBuilder = mock(ChatClient.Builder.class);
        var gateClient = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        when(gateBuilder.build()).thenReturn(gateClient);
        when(gateClient.prompt().user(anyString()).call().chatResponse()).thenReturn(of("""
                {"status":"SUFFICIENT","reason":"Source fragment explicitly gives the release date.",
                 "followUpQuery":"","sourceUrlsToCheck":[]}
                """));
        var checker = mock(WebSourceCheckService.class);
        var mapper = new ObjectMapper();

        values.putAll(new EvidenceGateNode(gateBuilder, mapper, 2, checker, events)
                .apply(new OverAllState(values)));

        assertEquals("SUFFICIENT", values.get("evidence_status"));
        assertEquals("FINAL", values.get("evidence_next"));
        assertEquals(List.of(), values.get("source_check_urls"));
        assertEquals(1, values.get("tool_call_count"));
        assertEquals("NOT_FETCHED", fragment.fetchStatus());
        assertFalse(fragment.isVerified());
        verifyNoInteractions(checker);

        var answerBuilder = mock(ChatClient.Builder.class);
        var answerClient = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        when(answerBuilder.build()).thenReturn(answerClient);
        when(answerClient.prompt(any(Prompt.class)).call().chatResponse()).thenReturn(of("""
                {"claims":[{"text":"The product release date was September 29, 2026.",
                  "evidenceIds":["%s"]}],"unresolved":""}
                """.formatted(fragment.evidenceId())));
        var working = mock(WorkingContext.class);
        com.dataresearch.agent.support.BudgetedPrompts.withoutHistory(working);
        clearInvocations(answerClient);

        var answer = new FinalAnswerNode(answerBuilder, working, events, mapper)
                .apply(new OverAllState(values));

        assertEquals("SUCCESS", answer.get("execution_status"));
        assertEquals(0, answer.get("answer_invalid_citations"));
        assertEquals(0, answer.get("answer_unsupported_claims"));
        assertEquals(1, ((List<?>) answer.get("answer_sources")).size());
        assertTrue(answer.get("answer").toString().contains("[1] release notes — " + fragment.url()));
        ArgumentCaptor<Prompt> prompt = ArgumentCaptor.forClass(Prompt.class);
        verify(answerClient).prompt(prompt.capture());
        assertTrue(prompt.getValue().getUserMessage().getText().contains(fragment.snippet()));
        assertTrue(prompt.getValue().getUserMessage().getText().contains(fragment.evidenceId()));
        verify(search).search("product release date");
        verifyNoInteractions(checker);
    }
}
