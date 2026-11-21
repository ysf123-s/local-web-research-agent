package com.dataresearch.agent.service;

import com.dataresearch.agent.Node.ResearchPlanNode.ResearchTask;
import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.context.ModelInputBudget;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.dataresearch.agent.service.TaskAgentLoopTest.call;
import static com.dataresearch.agent.service.TaskAgentLoopTest.text;
import static com.dataresearch.agent.service.TaskAgentLoopTest.toolCalls;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ResearchTaskSchedulerAgentModeTest {

    private static final AiSearchService.WebSource FRAGMENT = new AiSearchService.WebSource(
            "release notes", "https://example.org/release", "Version 4.1 is the current stable release.", "");

    private final TaskAgentLoopTest.ScriptedChatModel model = new TaskAgentLoopTest.ScriptedChatModel();
    private final HybridRetrievalService retrieval = mock(HybridRetrievalService.class);
    private final AiSearchService search = mock(AiSearchService.class);
    private final WebSourceCheckService sourceCheck = mock(WebSourceCheckService.class);
    private final ConversationEventStore eventStore = mock(ConversationEventStore.class);
    private final ResearchTaskQueryBuilder queryBuilder = mock(ResearchTaskQueryBuilder.class);
    private final SkillRegistry skills = new SkillRegistry(List.of());

    @Test
    void agentModeRunsTheToolLoopAndStillAppliesTaskAcceptance() {
        when(search.search(anyString())).thenReturn(new AiSearchService.AiSearchResult("", List.of(FRAGMENT)));
        when(queryBuilder.build(any(), anyList(), anyString(), anyString())).thenReturn("dependent query");
        model.reply(toolCalls(call("c1", "search_web", "{\"query\":\"first query\"}")));
        model.reply(text("T1 完成。"));
        model.reply(toolCalls(call("c2", "search_web", "{\"query\":\"dependent query\"}")));
        model.reply(text("T2 完成。"));
        var evaluator = evaluator("SUPPORTED", "", List.of());
        var scheduler = scheduler(evaluator, "agent");
        try {
            var findings = scheduler.execute(List.of(
                    new ResearchTask("T1", "first", "WEB", List.of(), "find fact"),
                    new ResearchTask("T2", "dependent", "WEB", List.of("T1"), "confirm fact")), "thread", "turn");

            assertEquals(List.of("SUPPORTED", "SUPPORTED"),
                    findings.stream().map(ResearchTaskScheduler.ResearchFinding::evidenceStatus).toList());
            assertEquals(4, model.prompts.size());
            // 依赖任务的建议检索词仍由原有的查询改写生成，再交给工具循环。
            assertEquals(true, model.prompts.get(2).getInstructions().get(1).getText().contains("dependent query"));
            verify(evaluator, times(2)).evaluate(anyList(), anyString(), anyString());
        }
        finally {
            scheduler.shutdown();
        }
    }

    @Test
    void agentModeDoesNotAddOuterRetriesOrPageChecks() {
        when(search.search(anyString())).thenReturn(new AiSearchService.AiSearchResult("", List.of(FRAGMENT)));
        model.reply(toolCalls(call("c1", "search_web", "{\"query\":\"first query\"}")));
        model.reply(text("证据不足。"));
        var evaluator = evaluator("INSUFFICIENT", "follow up query", List.of(FRAGMENT.url()));
        var scheduler = scheduler(evaluator, "agent");
        try {
            var finding = scheduler.execute(List.of(
                    new ResearchTask("T1", "first", "WEB", List.of(), "find fact")), "thread", "turn").get(0);

            assertEquals("INSUFFICIENT", finding.evidenceStatus());
            verify(search, times(1)).search(anyString());
            verify(sourceCheck, never()).fetchAll(anyList(), anyString());
            verify(evaluator, times(1)).evaluate(anyList(), anyString(), anyString());
        }
        finally {
            scheduler.shutdown();
        }
    }

    @Test
    void pipelineRemainsTheDefaultAndStillRetriesWithTheFollowUpQuery() {
        when(search.search(anyString())).thenReturn(new AiSearchService.AiSearchResult("", List.of(FRAGMENT)));
        var evaluator = evaluator("INSUFFICIENT", "follow up query", List.of());
        var scheduler = new ResearchTaskScheduler(retrieval, search, queryBuilder, eventStore, evaluator,
                1, 1, 12, sourceCheck, null, null);
        try {
            scheduler.execute(List.of(new ResearchTask("T1", "first", "WEB", List.of(), "find fact")),
                    "thread", "turn");

            verify(search).search("first");
            verify(search).search("follow up query");
            assertEquals(0, model.prompts.size());
        }
        finally {
            scheduler.shutdown();
        }
    }

    @Test
    void rejectsUnknownModesAndAgentModeWithoutALoop() {
        var evaluator = evaluator("SUPPORTED", "", List.of());
        assertThrows(IllegalArgumentException.class, () -> new ResearchTaskScheduler(retrieval, search, queryBuilder,
                eventStore, evaluator, 1, 1, 12, sourceCheck, null, null, loop(), "auto"));
        assertThrows(IllegalArgumentException.class, () -> new ResearchTaskScheduler(retrieval, search, queryBuilder,
                eventStore, evaluator, 1, 1, 12, sourceCheck, null, null, null, "agent"));
    }

    private ResearchTaskScheduler scheduler(ResearchTaskEvidenceEvaluator evaluator, String mode) {
        return new ResearchTaskScheduler(retrieval, search, queryBuilder, eventStore, evaluator,
                1, 1, 12, sourceCheck, null, null, loop(), mode);
    }

    private TaskAgentLoop loop() {
        return new TaskAgentLoop(ChatClient.builder(model), retrieval, search, sourceCheck, eventStore, null,
                ModelInputBudget.standalone(), skills, 4, 2);
    }

    private static ResearchTaskEvidenceEvaluator evaluator(String status, String followUp, List<String> urls) {
        ResearchTaskEvidenceEvaluator evaluator = mock(ResearchTaskEvidenceEvaluator.class);
        when(evaluator.evaluate(anyList(), anyString(), anyString())).thenAnswer(invocation -> {
            List<ResearchTaskScheduler.ResearchFinding> candidates = invocation.getArgument(0);
            Map<String, ResearchTaskEvidenceEvaluator.Evaluation> result = new LinkedHashMap<>();
            for (var candidate : candidates) {
                result.put(candidate.taskId(), new ResearchTaskEvidenceEvaluator.Evaluation(
                        candidate.taskId(), status, "验收结果", followUp, urls));
            }
            return result;
        });
        return evaluator;
    }
}