package com.dataresearch.agent.Node;

import com.alibaba.cloud.ai.graph.CompileConfig;
import com.alibaba.cloud.ai.graph.CompiledGraph;
import com.alibaba.cloud.ai.graph.KeyStrategy;
import com.alibaba.cloud.ai.graph.StateGraph;
import com.alibaba.cloud.ai.graph.checkpoint.config.SaverConfig;
import com.alibaba.cloud.ai.graph.checkpoint.savers.MemorySaver;
import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.context.ConversationEventStore.EventType;
import com.dataresearch.agent.context.ConversationEventStore.StoredEvent;
import com.dataresearch.agent.context.WorkingContext;
import com.dataresearch.agent.controller.ResearchController;
import com.dataresearch.agent.service.AiSearchService.WebSource;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static com.alibaba.cloud.ai.graph.StateGraph.END;
import static com.alibaba.cloud.ai.graph.StateGraph.START;
import static com.alibaba.cloud.ai.graph.action.AsyncEdgeAction.edge_async;
import static com.alibaba.cloud.ai.graph.action.AsyncNodeAction.node_async;
import static com.dataresearch.agent.support.ChatResponses.of;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 使用真实控制器、节点、上下文和研究图；外部服务由内存中的测试替身提供。 */
class AnswerTurnStateTest {

    @Test
    void directAnswerClearsPriorClaimsAndCitationsButKeepsHistoryInItsPrompt() throws Exception {
        Fixture fixture = new Fixture();
        Map<String, Object> first = fixture.firstResearch();
        List<StoredEvent> savedHistory = List.copyOf(fixture.messages);
        fixture.outputs.add("""
                {"route":"DIRECT","researchMode":"SIMPLE","answer":"Hello.","searchQuery":""}
                """);

        Map<String, Object> direct = fixture.controller.ask("Say hello.", "thread");

        assertEquals("DIRECT", direct.get("route"));
        assertEquals("SUCCESS", direct.get("execution_status"));
        assertEquals("Hello.", direct.get("answer"));
        assertEmptyAnswerFields(direct);
        assertEquals(List.of(), direct.get("web_evidence"));
        assertEquals(savedHistory, fixture.messages.subList(0, savedHistory.size()));
        assertEquals(first.get("answer"), savedHistory.get(1).payload().path("text").asText());
        ArgumentCaptor<Prompt> prompts = ArgumentCaptor.forClass(Prompt.class);
        verify(fixture.client, atLeastOnce()).prompt(prompts.capture());
        Prompt directPrompt = prompts.getAllValues().stream()
                .filter(prompt -> prompt.getUserMessage().getText().equals("Say hello."))
                .findFirst().orElseThrow();
        assertEquals(List.of(MessageType.SYSTEM, MessageType.USER, MessageType.ASSISTANT, MessageType.USER),
                directPrompt.getInstructions().stream().map(message -> message.getMessageType()).toList());
        assertEquals("What was the release date?", directPrompt.getInstructions().get(1).getText());
        assertEquals(first.get("answer"), directPrompt.getInstructions().get(2).getText());
        assertTrue(directPrompt.getInstructions().get(2).getText().contains("https://example.org/release"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void failedFinalAnswerDoesNotReturnPreviousClaimsOrCitations(boolean callFails) throws Exception {
        Fixture fixture = new Fixture();
        fixture.firstResearch();
        List<StoredEvent> savedHistory = List.copyOf(fixture.messages);
        fixture.outputs.add(Fixture.RESEARCH_ENTRY);
        fixture.outputs.add(callFails ? new IllegalStateException("Injected final generation failure")
                : "{\"claims\":[],\"unresolved\":\"\"}");

        Map<String, Object> failed = fixture.controller.ask("Research again.", "thread");

        assertEquals("FAILED", failed.get("execution_status"));
        assertEquals("", failed.get("answer"));
        assertEmptyAnswerFields(failed);
        assertTrue(failed.get("execution_error").toString().contains(callFails
                ? "Injected final generation failure" : "没有返回任何结论"));
        assertEquals(savedHistory, fixture.messages.subList(0, savedHistory.size()));
        assertEquals(savedHistory.size() + 1, fixture.messages.size(),
                "A failed final answer must not replace the previous assistant message");
    }

    @Test
    void nextSuccessfulResearchWritesOnlyItsOwnClaimsSourcesAndCounters() throws Exception {
        Fixture fixture = new Fixture();
        Map<String, Object> first = fixture.firstResearch();
        fixture.source = WebSource.verified("connection limits", "https://example.org/connection-limit",
                "candidate", "", "The recommended connection limit is 24.");
        fixture.outputs.add(Fixture.RESEARCH_ENTRY);
        fixture.outputs.add("""
                {"claims":[{"text":"The recommended connection limit is 24.",
                  "evidenceIds":["%s"]}],"unresolved":""}
                """.formatted(fixture.source.evidenceId()));

        Map<String, Object> next = fixture.controller.ask("What is the connection limit?", "thread");

        assertEquals("SUCCESS", next.get("execution_status"));
        assertEquals(1, ((List<?>) next.get("answer_claims")).size());
        assertEquals(1, ((List<?>) next.get("answer_sources")).size());
        assertEquals(fixture.source.evidenceId(), fixture.mapper.valueToTree(next.get("answer_sources"))
                .get(0).path("id").asText());
        assertEquals(0, next.get("answer_unsupported_claims"));
        assertEquals(0, next.get("answer_invalid_citations"));
        assertEquals(0, next.get("answer_mismatched_citations"));
        assertEquals(3, ((List<?>) first.get("answer_claims")).size(),
                "The previous response must remain an independent result");
    }

    private static void assertEmptyAnswerFields(Map<String, Object> response) {
        assertEquals(List.of(), response.get("answer_claims"));
        assertEquals(List.of(), response.get("answer_sources"));
        assertEquals(0, response.get("answer_unsupported_claims"));
        assertEquals(0, response.get("answer_invalid_citations"));
        assertEquals(0, response.get("answer_mismatched_citations"));
    }

    private static final class Fixture {
        private static final String RESEARCH_ENTRY = """
                {"route":"WEB","researchMode":"SIMPLE","answer":"","searchQuery":"research query"}
                """;
        private final ObjectMapper mapper = new ObjectMapper();
        private final ChatClient.Builder builder = mock(ChatClient.Builder.class);
        private final ChatClient client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        private final ConversationEventStore events = mock(ConversationEventStore.class);
        private final List<StoredEvent> messages = new ArrayList<>();
        private final Deque<Object> outputs = new ArrayDeque<>();
        private final AtomicLong eventIds = new AtomicLong();
        private final ResearchController controller;
        private WebSource source = WebSource.verified("release notes", "https://example.org/release",
                "candidate", "", "The product release date was September 29, 2026.");

        private Fixture() throws Exception {
            when(builder.build()).thenReturn(client);
            when(client.prompt(any(Prompt.class)).call().chatResponse()).thenAnswer(invocation -> {
                Object output = outputs.removeFirst();
                if (output instanceof RuntimeException exception) {
                    throw exception;
                }
                return of((String) output);
            });
            when(events.appendUser(anyString(), anyString(), anyString())).thenAnswer(invocation ->
                    append(invocation.getArgument(1), EventType.USER_MESSAGE, invocation.getArgument(2)));
            when(events.saveDirectAnswer(anyString(), anyString(), anyLong(), any())).thenAnswer(invocation -> {
                ConversationEventStore.DirectAnswer direct = invocation.getArgument(3);
                append(invocation.getArgument(1), EventType.ASSISTANT_MESSAGE, direct.answer());
                return direct;
            });
            when(events.saveFinalAnswer(anyString(), anyString(), anyLong(), any())).thenAnswer(invocation -> {
                Map<String, Object> updates = invocation.getArgument(3);
                append(invocation.getArgument(1), EventType.ASSISTANT_MESSAGE, (String) updates.get("answer"));
                return updates;
            });
            when(events.latestCompaction(anyString(), anyString(), anyLong())).thenReturn(Optional.empty());
            when(events.history(anyString(), anyLong(), anyLong())).thenAnswer(invocation -> {
                long after = invocation.getArgument(1);
                long before = invocation.getArgument(2);
                return messages.stream().filter(event -> event.id() > after && event.id() < before).toList();
            });
            WorkingContext context = new WorkingContext(builder, events, 100000, 100000, 1000, 1000, 2);
            // 保留生产环境的入口、直接回答和最终回答路由；仅研究工具的结果使用测试替身。
            CompiledGraph graph = new StateGraph(KeyStrategy.builder()
                    .defaultStrategy(KeyStrategy.REPLACE).build())
                    .addNode("entry", node_async(new EntryNode(builder, context, events)))
                    .addNode("research_fixture", node_async(state -> Map.of(
                            "web_evidence", List.of(source), "web_status", "OK",
                            "evidence_status", "SUFFICIENT")))
                    .addNode("final_answer", node_async(new FinalAnswerNode(builder, context, events, mapper)))
                    .addEdge(START, "entry")
                    .addConditionalEdges("entry", edge_async(state -> state.value("route", "")),
                            Map.of("DIRECT", END, "WEB", "research_fixture"))
                    .addEdge("research_fixture", "final_answer")
                    .addEdge("final_answer", END)
                    .compile(CompileConfig.builder().saverConfig(SaverConfig.builder()
                            .register(new MemorySaver()).build()).build());
            controller = new ResearchController(graph, events);
            clearInvocations(client);
        }

        private long append(String turnId, EventType type, String text) {
            long id = eventIds.incrementAndGet();
            messages.add(new StoredEvent(id, turnId, type, "", mapper.createObjectNode().put("text", text)));
            return id;
        }

        private Map<String, Object> firstResearch() {
            outputs.add(RESEARCH_ENTRY);
            outputs.add("""
                    {"claims":[
                      {"text":"The product release date was September 29, 2026.","evidenceIds":["%s"]},
                      {"text":"The event was hosted on the Moon.","evidenceIds":["W-ffffffffffffffff"]},
                      {"text":"Lunar oxygen rocket engines accelerate astronauts.","evidenceIds":["%s"]}
                    ],"unresolved":""}
                    """.formatted(source.evidenceId(), source.evidenceId()));
            Map<String, Object> first = controller.ask("What was the release date?", "thread");
            assertEquals("SUCCESS", first.get("execution_status"));
            assertEquals(3, ((List<?>) first.get("answer_claims")).size());
            assertEquals(1, ((List<?>) first.get("answer_sources")).size());
            assertEquals(1, first.get("answer_unsupported_claims"),
                    "Only the unknown ID lacks a reference; low overlap is diagnostic");
            assertEquals(1, first.get("answer_invalid_citations"));
            assertEquals(1, first.get("answer_mismatched_citations"));
            return first;
        }
    }
}
