package com.dataresearch.agent.service;

import com.dataresearch.agent.Node.ResearchPlanNode.ResearchTask;
import com.dataresearch.agent.context.ConversationEventStore;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;

import java.util.List;
import java.util.Map;

import static com.dataresearch.agent.support.ChatResponses.of;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ResearchTaskQueryBuilderTest {

    @Test
    void supportedApiFragmentIsIncludedWhenRewritingADependentQuery() {
        var clientBuilder = mock(ChatClient.Builder.class);
        var client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        when(clientBuilder.build()).thenReturn(client);
        when(client.prompt().user(anyString()).call().chatResponse())
                .thenReturn(of("{\"query\":\"official release compatibility\"}"));
        var api = new AiSearchService.WebSource("release", "https://example.org/release",
                "The product version is 4.1.1.", "");
        var finding = new ResearchTaskScheduler.ResearchFinding("T1", "version?", "WEB", List.of(),
                "find version", "SUCCEEDED", "SUPPORTED", "", List.of(), "", List.of(api), "");
        var task = new ResearchTask("T2", "compatibility?", "WEB", List.of("T1"), "find compatibility");
        var builder = new ResearchTaskQueryBuilder(clientBuilder, mock(ConversationEventStore.class));

        assertEquals("official release compatibility", builder.build(task, List.of(finding), "thread", "turn"));

        var prompt = ArgumentCaptor.forClass(String.class);
        verify(client.prompt(), times(2)).user(prompt.capture());
        assertTrue(prompt.getValue().contains(api.snippet()));
        assertTrue(prompt.getValue().contains(api.evidenceId()));
    }

    @Test
    void rewritesWithPriorEvidenceButNotWholeParentDocument() {
        ChatClient.Builder clientBuilder = mock(ChatClient.Builder.class);
        ChatClient client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        ConversationEventStore eventStore = mock(ConversationEventStore.class);
        when(clientBuilder.build()).thenReturn(client);
        when(client.prompt().user(anyString()).call().chatResponse())
                .thenReturn(of("{\"query\":\"pgvector HNSW index options\"}"));
        var hit = new VectorDocumentService.SearchHit(
                "hit-1", "PostgreSQL supports pgvector", "parent-1",
                "database design", "DO_NOT_SEND_FULL_PARENT_TEXT", Map.of(), 1.0);
        var finding = new ResearchTaskScheduler.ResearchFinding(
                "T1", "which database is used?", "LOCAL_DATA", List.of(), "find database",
                "SUCCEEDED", "PRESENT", "", List.of(new HybridRetrievalService.RetrievalHit(
                        hit.id(), hit.text(), hit.parentId(), hit.parentTitle(), hit.parentText(),
                        hit.metadata(), 1.0, List.of("DENSE"))),
                "", List.of(), "");
        ResearchTask task = new ResearchTask("T2", "what index options does it support?",
                "WEB", List.of("T1"), "compare options");
        ResearchTaskQueryBuilder builder = new ResearchTaskQueryBuilder(clientBuilder, eventStore);

        String query = builder.build(task, List.of(finding), "thread-1", "turn-1");

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(client.prompt(), times(2)).user(prompt.capture());
        String actualPrompt = prompt.getAllValues().get(1);
        assertEquals("pgvector HNSW index options", query);
        assertTrue(actualPrompt.contains("PostgreSQL supports pgvector"));
        assertFalse(actualPrompt.contains("DO_NOT_SEND_FULL_PARENT_TEXT"));
        // 改写也是一次模型调用，必须能按 turn_id 查到它的耗时。
        verify(eventStore).appendLlmCall(eq("thread-1"), eq("turn-1"), anyString(),
                eq("ResearchTaskQueryBuilder[T2]"), eq(1));
        verify(eventStore).appendLlmResult(eq("thread-1"), eq("turn-1"), anyString(),
                eq("OK"), anyLong(), any(), isNull());
    }

    @Test
    void independentTaskUsesOriginalQuestionWithoutCallingModel() {
        ChatClient.Builder clientBuilder = mock(ChatClient.Builder.class);
        ChatClient client = mock(ChatClient.class);
        ConversationEventStore eventStore = mock(ConversationEventStore.class);
        when(clientBuilder.build()).thenReturn(client);
        ResearchTaskQueryBuilder builder = new ResearchTaskQueryBuilder(clientBuilder, eventStore);
        ResearchTask task = new ResearchTask("T1", "original query", "WEB", List.of(), "source");

        assertEquals("original query", builder.build(task, List.of(), "thread-1", "turn-1"));
        verifyNoInteractions(client);
        // 没调模型就不该留下调用事件，否则事件流里会出现查不到对应请求的耗时。
        verifyNoInteractions(eventStore);
    }
}
