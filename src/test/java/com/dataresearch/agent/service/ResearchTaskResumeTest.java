package com.dataresearch.agent.service;

import com.dataresearch.agent.Node.ResearchPlanNode.ResearchTask;
import com.dataresearch.agent.Node.ResearchTaskSchedulerNode;
import com.alibaba.cloud.ai.graph.OverAllState;
import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.service.ResearchTaskScheduler.ResearchFinding;
import com.dataresearch.agent.service.ResearchTaskScheduler.TaskRepair;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ResearchTaskResumeTest {
    private static final class Stop extends Error { }
    private static final List<ResearchTask> PLAN = List.of(
            new ResearchTask("A", "first", "WEB", List.of(), "fact"),
            new ResearchTask("B", "second", "WEB", List.of(), "fact"),
            new ResearchTask("C", "third", "WEB", List.of("A", "B"), "fact"));

    /** 通过 JSON 序列化再反序列化，模拟新组件读取持久化状态，不与旧组件共享对象。 */
    private static final class Fixture {
        final ObjectMapper mapper = new ObjectMapper();
        final ResearchTaskProgressStore store = mock(ResearchTaskProgressStore.class);
        final ConversationEventStore events = mock(ConversationEventStore.class);
        final AiSearchService search = mock(AiSearchService.class);
        final ResearchTaskQueryBuilder queries = mock(ResearchTaskQueryBuilder.class);
        final ResearchTaskEvidenceEvaluator evaluator = mock(ResearchTaskEvidenceEvaluator.class);
        final Map<String, String> saved = new LinkedHashMap<>();
        final Map<String, ResearchTaskProgressStore.Counts> counts = new ConcurrentHashMap<>();
        boolean stopOnRetryReservation;

        Fixture() throws Exception {
            when(search.search(anyString())).thenReturn(new AiSearchService.AiSearchResult("", List.of(
                    new AiSearchService.WebSource("official", "https://example.org/fact", "supported fact", ""))));
            when(queries.build(any(), anyList(), anyString(), anyString())).thenReturn("third");
            when(events.appendToolCall(anyString(), anyString(), anyString(), anyString(), any()))
                    .thenAnswer(invocation -> {
                        Map<?, ?> args = invocation.getArgument(4);
                        String tool = invocation.getArgument(3);
                        counts.compute(String.valueOf(args.get("taskId")), (id, old) -> {
                            var c = old == null ? new ResearchTaskProgressStore.Counts(0, 0, 0) : old;
                            return new ResearchTaskProgressStore.Counts(
                                    c.local() + (tool.equals("local_hybrid_retrieval") ? 1 : 0),
                                    c.web() + (tool.equals("ai_web_search") ? 1 : 0),
                                    c.pages() + (tool.equals("web_source_check") ? 1 : 0));
                        });
                        return 1L;
                    });
            when(store.calls(anyString(), anyString())).thenAnswer(invocation ->
                    new ResearchTaskProgressStore.Calls(counts.values().stream().mapToInt(c -> c.local() + c.web() + c.pages()).sum(),
                            Map.copyOf(counts)));
            when(store.open(anyString(), anyString(), anyString(), anyList(), anyList(), anyList(), anyInt(), anyInt()))
                    .thenAnswer(invocation -> {
                        String phase = invocation.getArgument(2);
                        return saved.containsKey(phase) ? mapper.readValue(saved.get(phase), ResearchTaskProgressStore.Progress.class)
                                : ResearchTaskProgressStore.Progress.empty(invocation.getArgument(3), invocation.getArgument(4),
                                        invocation.getArgument(5), invocation.getArgument(6), invocation.getArgument(7));
                    });
            doAnswer(invocation -> {
                var p = (ResearchTaskProgressStore.Progress) invocation.getArgument(3);
                saved.put(invocation.getArgument(2), mapper.writeValueAsString(p));
                if (stopOnRetryReservation && !p.retriesStarted().isEmpty() && p.retryResults().isEmpty()) throw new Stop();
                return null;
            }).when(store).save(anyString(), anyString(), anyString(), any());
            supported();
        }

        void supported() {
            doAnswer(invocation -> {
                List<ResearchFinding> findings = invocation.getArgument(0);
                Map<String, ResearchTaskEvidenceEvaluator.Evaluation> result = new LinkedHashMap<>();
                findings.forEach(f -> result.put(f.taskId(), new ResearchTaskEvidenceEvaluator.Evaluation(
                        f.taskId(), "SUPPORTED", "confirmed", "")));
                return result;
            }).when(evaluator).evaluate(anyList(), anyString(), anyString());
        }

        ResearchTaskScheduler scheduler(int limit, int retries) {
            return scheduler(limit, retries, null);
        }

        ResearchTaskScheduler scheduler(int limit, int retries, WebSourceCheckService checker) {
            return new ResearchTaskScheduler(mock(HybridRetrievalService.class), search, queries, events,
                    evaluator, 2, retries, limit, checker, store);
        }

        ResearchTaskProgressStore.Progress progress(String phase) throws Exception {
            return mapper.readValue(saved.get(phase), ResearchTaskProgressStore.Progress.class);
        }
    }

    @Test
    void rebuiltSchedulerSkipsSavedTasksAndReusesSavedRawC() throws Exception {
        Fixture f = new Fixture();
        when(f.evaluator.evaluate(anyList(), anyString(), anyString())).thenAnswer(invocation -> {
            List<ResearchFinding> items = invocation.getArgument(0);
            if (items.stream().anyMatch(item -> item.taskId().equals("C"))) throw new Stop();
            Map<String, ResearchTaskEvidenceEvaluator.Evaluation> result = new LinkedHashMap<>();
            items.forEach(item -> result.put(item.taskId(), new ResearchTaskEvidenceEvaluator.Evaluation(
                    item.taskId(), "SUPPORTED", "confirmed", "")));
            return result;
        });
        var first = f.scheduler(4, 0);
        try { assertThrows(Stop.class, () -> first.execute(PLAN, "thread", "turn")); }
        finally { first.shutdown(); }
        assertEquals(List.of("A", "B"), new ArrayList<>(f.progress("INITIAL").completed().keySet()));
        f.supported();
        var resumed = f.scheduler(20, 1);
        try {
            var findings = resumed.execute(PLAN, "thread", "turn");
            assertEquals(List.of("SUPPORTED", "SUPPORTED", "SUPPORTED"), findings.stream().map(ResearchFinding::evidenceStatus).toList());
            verify(f.search).search("first");
            verify(f.search).search("second");
            verify(f.search).search("third");
            assertEquals(4, f.progress("INITIAL").toolLimit());
            assertEquals(0, f.progress("INITIAL").retryLimit());
        }
        finally { resumed.shutdown(); }
    }

    @Test
    void reconcilingCallCountsKeepsTheConfirmedEvidenceOfAPartlySupportedTask() throws Exception {
        // 2026-11-21 服务器评测发现：有进度存储时，调用计数核对重建了记录，验收给出的 confirmedEvidenceIds 被清空。
        Fixture f = new Fixture();
        var source = new AiSearchService.WebSource("official", "https://example.org/fact", "supported fact", "");
        when(f.evaluator.evaluate(anyList(), anyString(), anyString())).thenReturn(Map.of(
                "A", new ResearchTaskEvidenceEvaluator.Evaluation("A", "INSUFFICIENT", "只确认了一部分", "",
                        List.of(), List.of(), List.of(source.evidenceId()))));
        var scheduler = f.scheduler(4, 0);
        try {
            var findings = scheduler.execute(List.of(PLAN.get(0)), "thread", "turn");

            assertEquals("INSUFFICIENT", findings.get(0).evidenceStatus());
            assertEquals(1, findings.get(0).webCallCount());
            assertEquals(List.of(source.evidenceId()), findings.get(0).confirmedEvidenceIds());
            assertEquals(List.of(source.evidenceId()),
                    f.progress("INITIAL").completed().get("A").confirmedEvidenceIds());
        }
        finally { scheduler.shutdown(); }
    }

    @Test
    void interruptedRetryReservationDoesNotGrantAnotherRetry() throws Exception {
        Fixture f = new Fixture();
        var tasks = List.of(PLAN.get(0));
        when(f.evaluator.evaluate(anyList(), anyString(), anyString())).thenReturn(Map.of(
                "A", new ResearchTaskEvidenceEvaluator.Evaluation("A", "INSUFFICIENT", "missing", "follow up")));
        f.stopOnRetryReservation = true;
        var first = f.scheduler(5, 1);
        try { assertThrows(Stop.class, () -> first.execute(tasks, "thread", "turn")); }
        finally { first.shutdown(); }
        f.stopOnRetryReservation = false;
        var resumed = f.scheduler(5, 1);
        try {
            var findings = resumed.execute(tasks, "thread", "turn");
            assertEquals("INSUFFICIENT", findings.get(0).evidenceStatus());
            assertEquals(1, findings.get(0).webCallCount());
            verify(f.search, times(1)).search(anyString());
            assertTrue(f.progress("INITIAL").retriesStarted().contains("A"));
        }
        finally { resumed.shutdown(); }
    }

    @Test
    void savedRetryResultIsReassessedWithoutAnotherToolCall() throws Exception {
        Fixture f = new Fixture();
        var tasks = List.of(PLAN.get(0));
        when(f.evaluator.evaluate(anyList(), anyString(), anyString())).thenAnswer(invocation -> {
            List<ResearchFinding> items = invocation.getArgument(0);
            if (items.get(0).webCallCount() == 2) throw new Stop();
            return Map.of("A", new ResearchTaskEvidenceEvaluator.Evaluation("A", "INSUFFICIENT", "missing", "follow up"));
        });
        var first = f.scheduler(5, 1);
        try { assertThrows(Stop.class, () -> first.execute(tasks, "thread", "turn")); }
        finally { first.shutdown(); }
        f.supported();
        var resumed = f.scheduler(5, 1);
        try {
            var finding = resumed.execute(tasks, "thread", "turn").get(0);
            assertEquals(2, finding.webCallCount());
            assertEquals("SUPPORTED", finding.evidenceStatus());
            verify(f.search, times(2)).search(anyString());
        }
        finally { resumed.shutdown(); }
    }

    @Test
    void unsavedToolAttemptStillConsumesTheOriginalBudget() throws Exception {
        Fixture f = new Fixture();
        var p = ResearchTaskProgressStore.Progress.empty(PLAN, List.of(), List.of(), 3, 0);
        p.completed().put("A", supportedFinding(PLAN.get(0), 1));
        p.completed().put("B", supportedFinding(PLAN.get(1), 1));
        f.saved.put("INITIAL", f.mapper.writeValueAsString(p));
        f.counts.put("A", new ResearchTaskProgressStore.Counts(0, 1, 0));
        f.counts.put("B", new ResearchTaskProgressStore.Counts(0, 1, 0));
        f.counts.put("C", new ResearchTaskProgressStore.Counts(0, 1, 0));
        var resumed = f.scheduler(99, 1);
        try {
            var findings = resumed.execute(PLAN, "thread", "turn");
            assertEquals("SKIPPED", findings.get(2).status());
            assertEquals(1, findings.get(2).webCallCount());
            assertEquals(3, findings.stream().mapToInt(ResearchFinding::webCallCount).sum());
            verifyNoInteractions(f.search);
        }
        finally { resumed.shutdown(); }
    }

    @Test
    void repairResumeKeepsInitialFindingsAndSkipsAlreadyRepairedTasks() throws Exception {
        Fixture f = new Fixture();
        List<ResearchFinding> previous = List.of(supportedFinding(PLAN.get(0), 1),
                supportedFinding(PLAN.get(1), 1).withEvidenceAssessment("INSUFFICIENT", "missing"),
                new ResearchFinding("C", "third", "WEB", List.of("A", "B"), "fact", "SKIPPED",
                        "NOT_EVALUATED", "blocked", List.of(), "", List.of(), "", 0, 0));
        f.counts.put("A", new ResearchTaskProgressStore.Counts(0, 1, 0));
        f.counts.put("B", new ResearchTaskProgressStore.Counts(0, 1, 0));
        var requests = List.of(new TaskRepair("B", "repair second"));
        AtomicBoolean stop = new AtomicBoolean(true);
        when(f.evaluator.evaluate(anyList(), anyString(), anyString())).thenAnswer(invocation -> {
            List<ResearchFinding> items = invocation.getArgument(0);
            if (stop.get() && items.get(0).taskId().equals("C")) throw new Stop();
            return Map.of(items.get(0).taskId(), new ResearchTaskEvidenceEvaluator.Evaluation(
                    items.get(0).taskId(), "SUPPORTED", "confirmed", ""));
        });
        var first = f.scheduler(4, 1);
        try { assertThrows(Stop.class, () -> first.repair(PLAN, previous, requests, "thread", "turn")); }
        finally { first.shutdown(); }
        assertEquals(List.of("B"), new ArrayList<>(f.progress("REPAIR").completed().keySet()));
        stop.set(false);
        var resumed = f.scheduler(99, 1);
        try {
            var findings = resumed.repair(PLAN, previous, requests, "thread", "turn");
            assertEquals(previous.get(0), findings.get(0));
            assertEquals(List.of("SUPPORTED", "SUPPORTED", "SUPPORTED"), findings.stream().map(ResearchFinding::evidenceStatus).toList());
            assertEquals(4, findings.stream().mapToInt(ResearchFinding::webCallCount).sum());
            verify(f.search).search("repair second");
            verify(f.search).search("third");
            assertFalse(f.saved.containsKey("INITIAL"));
        }
        finally { resumed.shutdown(); }
    }

    @Test
    void progressFailureEscapesNodeWithoutClearingResultsOrAdvancingToAnswer() {
        var scheduler = mock(ResearchTaskScheduler.class);
        when(scheduler.execute(anyList(), anyString(), anyString())).thenThrow(
                new ResearchTaskProgressStore.PersistenceFailure("storage failure", new IllegalStateException()));
        var node = new ResearchTaskSchedulerNode(scheduler, new ObjectMapper());
        assertThrows(ResearchTaskProgressStore.PersistenceFailure.class, () -> node.apply(new OverAllState(Map.of(
                "research_tasks", PLAN, "thread_id", "thread", "turn_id", "turn"))));
    }

    @Test
    void repairUsesOriginalLimitEvenIfRestartConfigurationRaisesIt() throws Exception {
        Fixture f = new Fixture();
        var task = PLAN.get(0);
        var previous = List.of(supportedFinding(task, 1).withEvidenceAssessment("INSUFFICIENT", "missing"));
        f.counts.put("A", new ResearchTaskProgressStore.Counts(0, 1, 0));
        when(f.store.initialLimits("thread", "turn")).thenReturn(
                java.util.Optional.of(new ResearchTaskProgressStore.Limits(1, 0)));
        var resumed = f.scheduler(99, 1);
        try {
            var findings = resumed.repair(List.of(task), previous, List.of(new TaskRepair("A", "repair first")), "thread", "turn");
            assertEquals(1, f.progress("REPAIR").toolLimit());
            assertEquals(1, findings.get(0).webCallCount());
            verifyNoInteractions(f.search);
        }
        finally { resumed.shutdown(); }
    }

    @Test
    void interruptedPageCheckIsChargedAndDoesNotGainAnotherCheckRound() throws Exception {
        Fixture f = new Fixture();
        var checker = mock(WebSourceCheckService.class);
        var source = new AiSearchService.WebSource("official", "https://example.org/fact", "supported fact", "");
        when(checker.selectCandidates(anyList(), anyList())).thenReturn(List.of(source));
        when(checker.fetchAll(anyList(), anyString())).thenThrow(new Stop());
        when(f.evaluator.evaluate(anyList(), anyString(), anyString())).thenReturn(Map.of("A",
                new ResearchTaskEvidenceEvaluator.Evaluation("A", "INSUFFICIENT", "needs body", "",
                        List.of(source.url()))));
        var first = f.scheduler(3, 0, checker);
        try { assertThrows(Stop.class, () -> first.execute(List.of(PLAN.get(0)), "thread", "turn")); }
        finally { first.shutdown(); }
        var resumed = f.scheduler(99, 1, checker);
        try {
            var finding = resumed.execute(List.of(PLAN.get(0)), "thread", "turn").get(0);
            assertEquals(1, finding.webCallCount());
            assertEquals(1, finding.sourceCheckCallCount());
            assertEquals("INSUFFICIENT", finding.evidenceStatus());
            verify(checker, times(1)).fetchAll(anyList(), anyString());
            verify(f.search, times(1)).search(anyString());
        }
        finally { resumed.shutdown(); }
    }

    private static ResearchFinding supportedFinding(ResearchTask task, int calls) {
        return new ResearchFinding(task.id(), task.question(), task.source(), task.dependsOn(), task.successCriteria(),
                "SUCCEEDED", "SUPPORTED", "confirmed", List.of(), "", List.of(new AiSearchService.WebSource(
                "official", "https://example.org/fact", "supported fact", "")), "", 0, calls);
    }
}
