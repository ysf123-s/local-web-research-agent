package com.dataresearch.agent.Node;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.context.ModelInputBudget;
import com.dataresearch.agent.context.WorkingContext;
import com.dataresearch.agent.service.AiSearchService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.dataresearch.agent.support.ChatResponses.of;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class EvidenceBudgetNodeTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final ChatClient.Builder builder = mock(ChatClient.Builder.class);
    private final ChatClient client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
    private final ConversationEventStore events = mock(ConversationEventStore.class);

    @Test
    void gateSendsAnInBudgetExcerptWithoutChangingItsCheckpointEvidence() throws Exception {
        when(builder.build()).thenReturn(client);
        when(client.prompt().user(anyString()).call().chatResponse()).thenReturn(of("""
                {"status":"SUFFICIENT","reason":"release date is provided","followUpQuery":"",
                 "taskRepairs":[],"sourceUrlsToCheck":[]}
                """));
        clearInvocations(client.prompt());
        var budget = new ModelInputBudget(7000, 7000, 0, 0);
        String content = "irrelevant text ".repeat(10000) + "release date is 2026-10-08.";
        var source = new AiSearchService.WebSource("official release", "https://example.org/release", content, "2026-10-08");
        var state = new OverAllState(Map.of("input", "release date", "route", "WEB",
                "web_evidence", List.of(source), "thread_id", "thread", "turn_id", "turn"));
        String before = mapper.writeValueAsString(state.data());
        var result = new EvidenceGateNode(builder, mapper, 2, null, events, budget).apply(state);
        assertEquals("SUFFICIENT", result.get("evidence_status"));
        var sent = ArgumentCaptor.forClass(String.class);
        verify(client.prompt()).user(sent.capture());
        assertTrue(budget.userTokens(sent.getValue()) <= budget.promptTokens());
        assertTrue(sent.getValue().contains("release date is 2026-10-08"));
        assertTrue(sent.getValue().contains("省略"));
        assertEquals(before, mapper.writeValueAsString(state.data()));
    }

    @Test
    void finalRejectsCitationsToEvidenceOmittedFromItsActualInput() throws Exception {
        when(builder.build()).thenReturn(client);
        List<AiSearchService.WebSource> sources = new ArrayList<>();
        for (int i = 0; i < 40; i++) sources.add(new AiSearchService.WebSource("official " + i,
                "https://example.org/" + "source-path-".repeat(40) + i, "release date is 2026-10-08.", "2026-10-08"));
        var first = sources.get(0);
        var last = sources.get(sources.size() - 1);
        when(client.prompt(any(Prompt.class)).call().chatResponse()).thenReturn(of(mapper.writeValueAsString(Map.of(
                "claims", List.of(Map.of("text", "release date is 2026-10-08.", "evidenceIds",
                        List.of(first.evidenceId(), last.evidenceId()))), "unresolved", ""))));
        when(events.saveFinalAnswer(anyString(), anyString(), anyLong(), any())).thenAnswer(invocation -> invocation.getArgument(3));
        var budget = new ModelInputBudget(5000, 5000, 0, 0);
        var context = new WorkingContext(builder, events, budget, 2);
        clearInvocations(client);
        var state = new OverAllState(Map.of("input", "release date", "route", "WEB", "web_evidence", sources,
                "thread_id", "thread", "turn_id", "turn", "current_user_event_id", 1L));
        String before = mapper.writeValueAsString(state.data());
        var result = new FinalAnswerNode(builder, context, events, mapper).apply(state);
        assertEquals("SUCCESS", result.get("execution_status"));
        assertEquals(1, result.get("answer_invalid_citations"));
        assertEquals(1, ((List<?>) result.get("answer_sources")).size());
        var sent = ArgumentCaptor.forClass(Prompt.class);
        verify(client).prompt(sent.capture());
        assertTrue(budget.estimate(sent.getValue()) <= budget.promptTokens());
        assertTrue(sent.getValue().getContents().contains(first.evidenceId()));
        assertFalse(sent.getValue().getContents().contains(last.evidenceId()));
        assertEquals(before, mapper.writeValueAsString(state.data()));
        verify(events).saveFinalAnswer("thread", "turn", 1L, result);
    }
}
