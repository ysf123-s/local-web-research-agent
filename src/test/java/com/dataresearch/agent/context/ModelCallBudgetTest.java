package com.dataresearch.agent.context;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.dataresearch.agent.Node.*;
import com.dataresearch.agent.service.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.LongFunction;

import static com.dataresearch.agent.support.ChatResponses.of;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ModelCallBudgetTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final ChatClient.Builder builder = mock(ChatClient.Builder.class);
    private final ChatClient client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
    private final ConversationEventStore events = mock(ConversationEventStore.class);

    @Test
    void springInjectsTheConfiguredBudgetIntoAllContextServices() {
        when(builder.build()).thenReturn(client);
        try (var spring = new AnnotationConfigApplicationContext()) {
            spring.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test-budget", Map.of(
                    "research.context.model-window-tokens", "100", "research.context.first-tier-input-tokens", "100",
                    "research.context.summary-output-reserve-tokens", "0", "research.context.autocompact-buffer-tokens", "0")));
            spring.registerBean(ChatClient.Builder.class, () -> builder);
            spring.registerBean(ConversationEventStore.class, () -> events);
            spring.registerBean(ObjectMapper.class, () -> mapper);
            spring.register(ModelInputBudget.class, WorkingContext.class,
                    ResearchTaskQueryBuilder.class, ResearchTaskEvidenceEvaluator.class);
            spring.refresh();
            var budget = spring.getBean(ModelInputBudget.class);
            assertEquals(100, budget.promptTokens());
            assertSame(budget, spring.getBean(WorkingContext.class).inputBudget());
            assertThrows(ModelInputBudget.Exceeded.class, () -> spring.getBean(ResearchTaskQueryBuilder.class).build(
                    new ResearchPlanNode.ResearchTask("T2", "release date", "WEB", List.of("T1"), "confirm date"),
                    List.of(finding()), "thread", "turn"));
            assertThrows(ModelInputBudget.Exceeded.class, () -> spring.getBean(ResearchTaskEvidenceEvaluator.class)
                    .evaluate(List.of(finding()), "thread", "turn"));
            verify(client, never()).prompt();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"ENTRY", "PLAN", "QUERY", "GATE", "FINAL", "TASK_EVALUATION"})
    void oversizedRequestsNeverReachTheModel(String stage) {
        when(builder.build()).thenReturn(client);
        var budget = new ModelInputBudget(100, 100, 0, 0);
        var context = new WorkingContext(builder, events, budget, 2);
        var state = new OverAllState(Map.of("input", "release date", "route", "WEB", "research_mode", "DEEP",
                "search_query", "release date", "thread_id", "thread", "turn_id", "turn", "current_user_event_id", 1L));
        switch (stage) {
            case "ENTRY" -> assertThrows(ModelInputBudget.Exceeded.class,
                    () -> new EntryNode(builder, context, events).apply(state));
            case "PLAN" -> assertEquals("FAILED",
                    new ResearchPlanNode(builder, events, budget).apply(state).get("execution_status"));
            case "QUERY" -> assertThrows(ModelInputBudget.Exceeded.class,
                    () -> new ResearchTaskQueryBuilder(builder, events, budget).build(
                            new ResearchPlanNode.ResearchTask("T2", "release date", "WEB", List.of("T1"), "confirm date"),
                            List.of(finding()), "thread", "turn"));
            case "GATE" -> {
                var result = new EvidenceGateNode(builder, mapper, 3, null, events, budget).apply(state);
                assertEquals("UNAVAILABLE", result.get("evidence_status"));
                assertTrue(result.get("evidence_gap").toString().contains("预算"));
            }
            case "FINAL" -> assertThrows(ModelInputBudget.Exceeded.class,
                    () -> new FinalAnswerNode(builder, context, events, mapper).apply(state));
            case "TASK_EVALUATION" -> assertThrows(ModelInputBudget.Exceeded.class,
                    () -> new ResearchTaskEvidenceEvaluator(builder, mapper, 3, events, budget)
                            .evaluate(List.of(finding()), "thread", "turn"));
            default -> fail(stage);
        }
        verify(client, never()).prompt();
        verify(client, never()).prompt(any(Prompt.class));
    }

    @Test
    void retryFeedbackCrossingBudgetStopsBeforeTheSecondRequest() {
        when(builder.build()).thenReturn(client);
        String invalid = """
                {"evaluations":[{"taskId":"T1","status":"INSUFFICIENT","reason":"read source",
                "followUpQuery":"","sourceUrlsToCheck":["https://example.org/not-available"]}]}
                """;
        String valid = """
                {"evaluations":[{"taskId":"T1","status":"INSUFFICIENT","reason":"no evidence",
                "followUpQuery":"","sourceUrlsToCheck":[]}]}
                """;
        when(client.prompt().user(anyString()).call().chatResponse()).thenReturn(of(invalid), of(valid));
        clearInvocations(client.prompt());
        new ResearchTaskEvidenceEvaluator(builder, mapper, 2, events).evaluate(List.of(finding()), "thread", "turn");
        var inputs = ArgumentCaptor.forClass(String.class);
        verify(client.prompt(), times(2)).user(inputs.capture());
        var estimator = ModelInputBudget.standalone();
        int firstTokens = (int) estimator.userTokens(inputs.getAllValues().get(0));
        assertTrue(estimator.userTokens(inputs.getAllValues().get(1)) > firstTokens);
        var budget = new ModelInputBudget(firstTokens, firstTokens, 0, 0);
        when(client.prompt().user(anyString()).call().chatResponse()).thenReturn(of(invalid));
        clearInvocations(client.prompt());
        assertThrows(ModelInputBudget.Exceeded.class,
                () -> new ResearchTaskEvidenceEvaluator(builder, mapper, 3, events, budget)
                        .evaluate(List.of(finding()), "thread", "turn"));
        verify(client.prompt(), times(1)).user(anyString());
    }

    @Test
    void oversizedPriorSummaryDoesNotSendAnOversizedCompactionRequest() {
        when(builder.build()).thenReturn(client);
        when(events.latestCompaction("thread", "turn", 3)).thenReturn(Optional.of(
                new ConversationEventStore.Compaction("large prior summary ".repeat(2000), 1)));
        when(events.history("thread", 1, 3)).thenReturn(List.of(new ConversationEventStore.StoredEvent(
                2, "old", ConversationEventStore.EventType.USER_MESSAGE, null, mapper.createObjectNode().put("text", "old"))));
        var context = new WorkingContext(builder, events, 1500, 1300, 300, 300, 0);
        assertThrows(IllegalStateException.class, () -> context.prepare("thread", "turn", 3, "rules", "question"));
        verify(client, never()).prompt(any(Prompt.class));
        verify(events, never()).appendCompaction(anyString(), anyString(), anyString(), anyLong());
    }

    @Test
    void doesNotPersistAnotherCompactionWhenOnlyEvidenceIsShortened() {
        when(builder.build()).thenReturn(client);
        when(events.latestCompaction("thread", "turn", 3)).thenReturn(Optional.of(
                new ConversationEventStore.Compaction("prior summary ".repeat(80), 2)));
        when(events.history("thread", 2, 3)).thenReturn(List.of());
        var budget = new ModelInputBudget(800, 800, 0, 0);
        var context = new WorkingContext(builder, events, budget, 0);
        var prompt = context.prepareBounded("thread", "turn", 3, "rules",
                allowance -> "evidence ".repeat((int) Math.max(0, allowance - 15)));
        assertTrue(budget.estimate(prompt) <= budget.promptTokens());
        assertTrue(prompt.getContents().contains("prior summary"));
        verifyNoInteractions(client);
        verify(events, never()).appendCompaction(anyString(), anyString(), anyString(), anyLong());
    }

    @Test
    void reservesSpaceForCompressedHistoryAndReusesItAtTheNextNode() {
        when(builder.build()).thenReturn(client);
        when(events.latestCompaction("thread", "turn", 3)).thenReturn(Optional.empty());
        when(events.history("thread", 0, 3)).thenReturn(List.of(new ConversationEventStore.StoredEvent(
                1, "old", ConversationEventStore.EventType.USER_MESSAGE, null,
                mapper.createObjectNode().put("text", "historical details ".repeat(800)))));
        when(client.prompt(any(Prompt.class)).call().chatResponse()).thenReturn(of("short saved history"));
        var budget = new ModelInputBudget(2000, 2000, 200, 1000);
        var context = new WorkingContext(builder, events, budget, 0);
        var allowances = new java.util.ArrayList<Long>();
        LongFunction<String> input = allowance -> {
            allowances.add(allowance);
            return "evidence ".repeat((int) Math.max(0, allowance - 15));
        };
        try (var run = context.openRun("thread", "turn", 3)) {
            Prompt first = context.prepareBounded("thread", "turn", 3, "rules", input);
            assertTrue(budget.estimate(first) <= budget.promptTokens());
            assertTrue(first.getContents().contains("short saved history"));
            clearInvocations(client);
            context.prepare("thread", "turn", 3, "other rules", "small input");
            verifyNoInteractions(client);
        }
        assertTrue(allowances.size() >= 2);
        assertTrue(allowances.get(allowances.size() - 1) < allowances.get(0));
        verify(events, times(1)).history("thread", 0, 3);
        verify(events, times(1)).appendCompaction("thread", "turn", "short saved history", 1);
    }

    private ResearchTaskScheduler.ResearchFinding finding() {
        return new ResearchTaskScheduler.ResearchFinding("T1", "release date", "WEB", List.of(),
                "confirm release date", "SUCCEEDED", "INSUFFICIENT", "no evidence", List.of(), "", List.of(), "");
    }
}
