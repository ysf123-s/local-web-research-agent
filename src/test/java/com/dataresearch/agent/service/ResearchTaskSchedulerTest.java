package com.dataresearch.agent.service;

import com.dataresearch.agent.Node.ResearchPlanNode.ResearchTask;
import com.dataresearch.agent.context.ConversationEventStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ResearchTaskSchedulerTest {

    @Test
    @Timeout(10)
    void waitsForSlowDependencyQueryAndContinuesAfterItReturns() throws Exception {
        AiSearchService search = mock(AiSearchService.class);
        ResearchTaskQueryBuilder queryBuilder = mock(ResearchTaskQueryBuilder.class);
        when(search.search(anyString())).thenReturn(new AiSearchService.AiSearchResult("", List.of(
                new AiSearchService.WebSource("official", "https://example.org/fact", "supported fact", ""))));
        CountDownLatch queryStarted = new CountDownLatch(1);
        CountDownLatch releaseQuery = new CountDownLatch(1);
        when(queryBuilder.build(any(), anyList(), anyString(), anyString())).thenAnswer(invocation -> {
            queryStarted.countDown();
            releaseQuery.await();
            return "slow dependent query";
        });
        var scheduler = new ResearchTaskScheduler(mock(HybridRetrievalService.class), search, queryBuilder,
                mock(ConversationEventStore.class), supportedEvaluator(), 2, 0);
        var tasks = List.of(
                new ResearchTask("T1", "first", "WEB", List.of(), "find fact"),
                new ResearchTask("T2", "dependent", "WEB", List.of("T1"), "confirm fact"));
        var execution = new FutureTask<>(() -> scheduler.execute(tasks, "thread", "turn"));
        Thread caller = new Thread(execution, "slow-query-test-caller");
        try {
            caller.start();
            assertTrue(queryStarted.await(3, TimeUnit.SECONDS));
            // 这是测试的观察等待时间，不是生产请求的截止时间。
            assertThrows(TimeoutException.class, () -> execution.get(300, TimeUnit.MILLISECONDS));
            verify(search, times(1)).search(anyString());
            releaseQuery.countDown();
            var findings = execution.get(3, TimeUnit.SECONDS);
            assertEquals(List.of("SUCCEEDED", "SUCCEEDED"), findings.stream()
                    .map(ResearchTaskScheduler.ResearchFinding::status).toList());
            assertEquals(List.of("SUPPORTED", "SUPPORTED"), findings.stream()
                    .map(ResearchTaskScheduler.ResearchFinding::evidenceStatus).toList());
            assertEquals(1, findings.get(1).webCallCount());
            verify(search).search("slow dependent query");
        }
        finally {
            releaseQuery.countDown();
            caller.interrupt();
            scheduler.shutdown();
            caller.join(3000);
        }
    }

    @Test
    void recordsDependencyQueryCallErrorsWithoutStartingItsSearch() {
        AiSearchService search = mock(AiSearchService.class);
        ResearchTaskQueryBuilder queryBuilder = mock(ResearchTaskQueryBuilder.class);
        when(search.search(anyString())).thenReturn(new AiSearchService.AiSearchResult("", List.of(
                new AiSearchService.WebSource("official", "https://example.org/fact", "supported fact", ""))));
        when(queryBuilder.build(any(), anyList(), anyString(), anyString()))
                .thenThrow(new IllegalStateException("LLM provider error"));
        var scheduler = new ResearchTaskScheduler(mock(HybridRetrievalService.class), search, queryBuilder,
                mock(ConversationEventStore.class), supportedEvaluator(), 2);
        try {
            var findings = scheduler.execute(List.of(
                    new ResearchTask("T1", "first", "WEB", List.of(), "find fact"),
                    new ResearchTask("T2", "dependent", "WEB", List.of("T1"), "confirm fact"),
                    new ResearchTask("T3", "last", "WEB", List.of("T2"), "confirm consequence")),
                    "thread", "turn");
            assertEquals("FAILED", findings.get(1).status());
            assertEquals("LLM provider error", findings.get(1).error());
            assertEquals(0, findings.get(1).webCallCount());
            assertEquals("SKIPPED", findings.get(2).status());
            verify(search, times(1)).search(anyString());
            verify(queryBuilder, times(1)).build(any(), anyList(), anyString(), anyString());
        }
        finally {
            scheduler.shutdown();
        }
    }

    @Test
    @Timeout(10)
    void interruptingTheCallerCancelsItsPendingDependencyQuery() throws Exception {
        AiSearchService search = mock(AiSearchService.class);
        ResearchTaskQueryBuilder queryBuilder = mock(ResearchTaskQueryBuilder.class);
        when(search.search(anyString())).thenReturn(new AiSearchService.AiSearchResult("", List.of(
                new AiSearchService.WebSource("official", "https://example.org/fact", "supported fact", ""))));
        CountDownLatch queryStarted = new CountDownLatch(1);
        CountDownLatch releaseQuery = new CountDownLatch(1);
        CountDownLatch queryInterrupted = new CountDownLatch(1);
        when(queryBuilder.build(any(), anyList(), anyString(), anyString())).thenAnswer(invocation -> {
            queryStarted.countDown();
            try {
                releaseQuery.await();
            }
            catch (InterruptedException exception) {
                queryInterrupted.countDown();
                throw exception;
            }
            return "dependent query";
        });
        var scheduler = new ResearchTaskScheduler(mock(HybridRetrievalService.class), search, queryBuilder,
                mock(ConversationEventStore.class), supportedEvaluator(), 2);
        AtomicBoolean interruptPreserved = new AtomicBoolean();
        var execution = new FutureTask<>(() -> {
            var findings = scheduler.execute(List.of(
                    new ResearchTask("T1", "first", "WEB", List.of(), "find fact"),
                    new ResearchTask("T2", "dependent", "WEB", List.of("T1"), "confirm fact")),
                    "thread", "turn");
            interruptPreserved.set(Thread.currentThread().isInterrupted());
            return findings;
        });
        Thread caller = new Thread(execution, "interrupted-query-test-caller");
        try {
            caller.start();
            assertTrue(queryStarted.await(3, TimeUnit.SECONDS));
            caller.interrupt();
            var findings = execution.get(3, TimeUnit.SECONDS);
            assertEquals("FAILED", findings.get(1).status());
            assertEquals("调度线程被中断", findings.get(1).error());
            assertEquals(0, findings.get(1).webCallCount());
            assertTrue(interruptPreserved.get());
            assertTrue(queryInterrupted.await(3, TimeUnit.SECONDS));
            verify(search, times(1)).search(anyString());
        }
        finally {
            releaseQuery.countDown();
            caller.interrupt();
            scheduler.shutdown();
            caller.join(3000);
        }
    }

    @Test
    @Timeout(10)
    void stoppingSchedulerCancelsQueuedTasksWithoutWaitingForADeadline() throws Exception {
        AiSearchService search = mock(AiSearchService.class);
        CountDownLatch searchStarted = new CountDownLatch(1);
        CountDownLatch releaseSearch = new CountDownLatch(1);
        when(search.search("first")).thenAnswer(invocation -> {
            searchStarted.countDown();
            releaseSearch.await();
            return new AiSearchService.AiSearchResult("", List.of());
        });
        var scheduler = new ResearchTaskScheduler(mock(HybridRetrievalService.class), search,
                mock(ResearchTaskQueryBuilder.class), mock(ConversationEventStore.class),
                supportedEvaluator(), 1, 0);
        var execution = new FutureTask<>(() -> scheduler.execute(List.of(
                new ResearchTask("T1", "first", "WEB", List.of(), "find fact"),
                new ResearchTask("T2", "queued", "WEB", List.of(), "find another fact")),
                "thread", "turn"));
        Thread caller = new Thread(execution, "stopped-scheduler-test-caller");
        try {
            caller.start();
            assertTrue(searchStarted.await(3, TimeUnit.SECONDS));
            scheduler.shutdown();
            var findings = execution.get(3, TimeUnit.SECONDS);
            assertEquals("FAILED", findings.get(0).status());
            assertEquals("FAILED", findings.get(1).status());
            assertEquals("任务执行已取消", findings.get(1).error());
            assertEquals(0, findings.get(1).webCallCount());
            verify(search, times(1)).search(anyString());
        }
        finally {
            releaseSearch.countDown();
            caller.interrupt();
            scheduler.shutdown();
            caller.join(3000);
        }
    }

    @Test
    void supportedApiFragmentsUnlockDependentTaskWithoutPageChecks() {
        AiSearchService search = mock(AiSearchService.class);
        ResearchTaskQueryBuilder queryBuilder = mock(ResearchTaskQueryBuilder.class);
        when(search.search(anyString())).thenReturn(new AiSearchService.AiSearchResult("", List.of(
                new AiSearchService.WebSource("official", "https://example.org/date",
                        "The release date is September 29, 2026.", ""))));
        when(queryBuilder.build(any(), anyList(), anyString(), anyString())).thenReturn("dependent query");
        var scheduler = new ResearchTaskScheduler(mock(HybridRetrievalService.class), search, queryBuilder,
                mock(ConversationEventStore.class), supportedEvaluator(), 2);
        try {
            var tasks = List.of(
                    new ResearchTask("T1", "first", "WEB", List.of(), "find date"),
                    new ResearchTask("T2", "dependent", "WEB", List.of("T1"), "confirm date"));
            var findings = scheduler.execute(tasks, "thread", "turn");
            assertEquals(List.of("SUPPORTED", "SUPPORTED"), findings.stream()
                    .map(ResearchTaskScheduler.ResearchFinding::evidenceStatus).toList());
            assertTrue(findings.stream().allMatch(finding -> finding.sourceCheckCallCount() == 0));
            verify(queryBuilder).build(eq(tasks.get(1)), anyList(), anyString(), anyString());
            verify(search).search("dependent query");
        }
        finally {
            scheduler.shutdown();
        }
    }

    @Test
    void runsIndependentTasksBeforeTheirDependentTask() {
        HybridRetrievalService retrieval = mock(HybridRetrievalService.class);
        AiSearchService search = mock(AiSearchService.class);
        ResearchTaskQueryBuilder queryBuilder = mock(ResearchTaskQueryBuilder.class);
        ConversationEventStore events = mock(ConversationEventStore.class);
        ResearchTaskEvidenceEvaluator evidenceEvaluator = supportedEvaluator();
        AtomicBoolean firstTaskDone = new AtomicBoolean();
        AtomicBoolean secondTaskDone = new AtomicBoolean();

        when(retrieval.search("first"))
                .thenAnswer(invocation -> {
                    firstTaskDone.set(true);
                    return new HybridRetrievalService.RetrievalResult(List.of(new HybridRetrievalService.RetrievalHit(
                            "hit-1", "project uses PostgreSQL", "parent-1", "database",
                            "project uses PostgreSQL", java.util.Map.of(), 1.0, List.of("DENSE"))), Map.of());
                });
        when(search.search(anyString()))
                .thenAnswer(invocation -> {
                    String query = invocation.getArgument(0, String.class);
                    if (query.equals("second")) {
                        secondTaskDone.set(true);
                    }
                    if (query.equals("third refined")) {
                        assertTrue(firstTaskDone.get() && secondTaskDone.get());
                    }
                    return new AiSearchService.AiSearchResult("answer", List.of(
                            AiSearchService.WebSource.verified("official", "https://example.org/source",
                                    "search snippet", "", "relevant fetched evidence")));
                });
        when(queryBuilder.build(any(), anyList(), anyString(), anyString())).thenAnswer(invocation -> {
            ResearchTask task = invocation.getArgument(0);
            List<ResearchTaskScheduler.ResearchFinding> predecessors = invocation.getArgument(1);
            assertEquals("T3", task.id());
            assertEquals(List.of("T1", "T2"), predecessors.stream()
                    .map(ResearchTaskScheduler.ResearchFinding::taskId).toList());
            return "third refined";
        });

        ResearchTaskScheduler scheduler = new ResearchTaskScheduler(
                retrieval, search, queryBuilder, events, evidenceEvaluator, 2);
        List<ResearchTask> tasks = List.of(
                new ResearchTask("T1", "first", "LOCAL_DATA", List.of(), "local"),
                new ResearchTask("T2", "second", "WEB", List.of(), "web"),
                new ResearchTask("T3", "third", "WEB", List.of("T1", "T2"), "combined"));

        List<ResearchTaskScheduler.ResearchFinding> findings =
                scheduler.execute(tasks, "thread", "turn");

        assertEquals(List.of("T1", "T2", "T3"), findings.stream()
                .map(ResearchTaskScheduler.ResearchFinding::taskId).toList());
        assertEquals(List.of("SUCCEEDED", "SUCCEEDED", "SUCCEEDED"), findings.stream()
                .map(ResearchTaskScheduler.ResearchFinding::status).toList());
        assertEquals(List.of("SUPPORTED", "SUPPORTED", "SUPPORTED"), findings.stream()
                .map(ResearchTaskScheduler.ResearchFinding::evidenceStatus).toList());
        verify(search).search("third refined");
        verify(queryBuilder, times(1)).build(eq(tasks.get(2)), anyList(), anyString(), anyString());
        scheduler.shutdown();
    }

    @Test
    void skipsTaskWhenDependencyFails() {
        HybridRetrievalService retrieval = mock(HybridRetrievalService.class);
        AiSearchService search = mock(AiSearchService.class);
        ResearchTaskQueryBuilder queryBuilder = mock(ResearchTaskQueryBuilder.class);
        ConversationEventStore events = mock(ConversationEventStore.class);
        ResearchTaskEvidenceEvaluator evidenceEvaluator = supportedEvaluator();
        when(retrieval.search("broken")).thenThrow(new IllegalStateException("database unavailable"));

        ResearchTaskScheduler scheduler = new ResearchTaskScheduler(
                retrieval, search, queryBuilder, events, evidenceEvaluator, 2);
        List<ResearchTask> tasks = List.of(
                new ResearchTask("T1", "broken", "LOCAL_DATA", List.of(), "local"),
                new ResearchTask("T2", "dependent", "WEB", List.of("T1"), "web"));

        List<ResearchTaskScheduler.ResearchFinding> findings =
                scheduler.execute(tasks, "thread", "turn");

        assertEquals("FAILED", findings.get(0).status());
        assertEquals("SKIPPED", findings.get(1).status());
        verifyNoInteractions(queryBuilder);
        scheduler.shutdown();
    }

    @Test
    void emptySuccessfulRetrievalDoesNotUnlockDependentTask() {
        HybridRetrievalService retrieval = mock(HybridRetrievalService.class);
        AiSearchService search = mock(AiSearchService.class);
        ResearchTaskQueryBuilder queryBuilder = mock(ResearchTaskQueryBuilder.class);
        ConversationEventStore events = mock(ConversationEventStore.class);
        ResearchTaskEvidenceEvaluator evidenceEvaluator = supportedEvaluator();
        when(retrieval.search("empty")).thenReturn(new HybridRetrievalService.RetrievalResult(List.of(), Map.of()));
        ResearchTaskScheduler scheduler = new ResearchTaskScheduler(
                retrieval, search, queryBuilder, events, evidenceEvaluator, 2);

        List<ResearchTaskScheduler.ResearchFinding> findings = scheduler.execute(List.of(
                new ResearchTask("T1", "empty", "LOCAL_DATA", List.of(), "find source"),
                new ResearchTask("T2", "dependent", "WEB", List.of("T1"), "verify fact")),
                "thread", "turn");

        assertEquals("SUCCEEDED", findings.get(0).status());
        assertEquals("INSUFFICIENT", findings.get(0).evidenceStatus());
        assertEquals("SKIPPED", findings.get(1).status());
        verifyNoInteractions(queryBuilder, search);
        scheduler.shutdown();
    }

    @Test
    void semanticEvidenceGapDoesNotUnlockDependentTask() {
        HybridRetrievalService retrieval = mock(HybridRetrievalService.class);
        AiSearchService search = mock(AiSearchService.class);
        ResearchTaskQueryBuilder queryBuilder = mock(ResearchTaskQueryBuilder.class);
        ConversationEventStore events = mock(ConversationEventStore.class);
        ResearchTaskEvidenceEvaluator evidenceEvaluator = mock(ResearchTaskEvidenceEvaluator.class);
        when(retrieval.search("present but irrelevant")).thenReturn(new HybridRetrievalService.RetrievalResult(List.of(
                new HybridRetrievalService.RetrievalHit(
                        "hit-1", "unrelated text", "parent-1", "title",
                        "unrelated parent text", Map.of(), 1.0, List.of("DENSE"))), Map.of()));
        when(evidenceEvaluator.evaluate(anyList(), anyString(), anyString())).thenReturn(Map.of(
                "T1", new ResearchTaskEvidenceEvaluator.Evaluation(
                        "T1", "INSUFFICIENT", "内容与 successCriteria 无关", "官方资料 具体日期")));

        ResearchTaskScheduler scheduler = new ResearchTaskScheduler(
                retrieval, search, queryBuilder, events, evidenceEvaluator, 2);

        List<ResearchTaskScheduler.ResearchFinding> findings = scheduler.execute(List.of(
                new ResearchTask("T1", "present but irrelevant", "LOCAL_DATA", List.of(), "find date"),
                new ResearchTask("T2", "dependent", "WEB", List.of("T1"), "verify date")),
                "thread", "turn");

        assertEquals("INSUFFICIENT", findings.get(0).evidenceStatus());
        assertEquals("SKIPPED", findings.get(1).status());
        verifyNoInteractions(queryBuilder, search);
        scheduler.shutdown();
    }

    @Test
    void failedSemanticEvaluationDoesNotUnlockDependentTask() {
        HybridRetrievalService retrieval = mock(HybridRetrievalService.class);
        AiSearchService search = mock(AiSearchService.class);
        ResearchTaskQueryBuilder queryBuilder = mock(ResearchTaskQueryBuilder.class);
        ConversationEventStore events = mock(ConversationEventStore.class);
        ResearchTaskEvidenceEvaluator evidenceEvaluator = mock(ResearchTaskEvidenceEvaluator.class);
        when(retrieval.search("evidence")).thenReturn(new HybridRetrievalService.RetrievalResult(List.of(
                new HybridRetrievalService.RetrievalHit(
                        "hit-1", "evidence", "parent-1", "title", "evidence",
                        Map.of(), 1.0, List.of("DENSE"))), Map.of()));
        when(evidenceEvaluator.evaluate(anyList(), anyString(), anyString()))
                .thenThrow(new IllegalStateException("model unavailable"));

        ResearchTaskScheduler scheduler = new ResearchTaskScheduler(
                retrieval, search, queryBuilder, events, evidenceEvaluator, 2);

        List<ResearchTaskScheduler.ResearchFinding> findings = scheduler.execute(List.of(
                new ResearchTask("T1", "evidence", "LOCAL_DATA", List.of(), "find fact"),
                new ResearchTask("T2", "dependent", "WEB", List.of("T1"), "verify fact")),
                "thread", "turn");

        assertEquals("INSUFFICIENT", findings.get(0).evidenceStatus());
        assertEquals("SKIPPED", findings.get(1).status());
        verifyNoInteractions(queryBuilder, search);
        scheduler.shutdown();
    }

    @Test
    void retriesADeepWebTaskBeforeUnlockingItsDependentTask() {
        HybridRetrievalService retrieval = mock(HybridRetrievalService.class);
        AiSearchService search = mock(AiSearchService.class);
        ResearchTaskQueryBuilder queryBuilder = mock(ResearchTaskQueryBuilder.class);
        ConversationEventStore events = mock(ConversationEventStore.class);
        ResearchTaskEvidenceEvaluator evidenceEvaluator = mock(ResearchTaskEvidenceEvaluator.class);
        AtomicInteger evaluationCalls = new AtomicInteger();

        when(search.search(anyString())).thenAnswer(invocation -> {
            String query = invocation.getArgument(0, String.class);
            return new AiSearchService.AiSearchResult("answer for " + query, List.of(
                    AiSearchService.WebSource.verified(
                            query, "https://example.org/" + evaluationCalls.get(),
                            "search snippet", "", "relevant fetched evidence")));
        });
        when(queryBuilder.build(any(), anyList(), anyString(), anyString())).thenReturn("dependent query");
        when(evidenceEvaluator.evaluate(anyList(), anyString(), anyString())).thenAnswer(invocation -> {
            int call = evaluationCalls.incrementAndGet();
            List<ResearchTaskScheduler.ResearchFinding> candidates = invocation.getArgument(0);
            Map<String, ResearchTaskEvidenceEvaluator.Evaluation> result = new LinkedHashMap<>();
            for (ResearchTaskScheduler.ResearchFinding candidate : candidates) {
                if (call == 1 && candidate.taskId().equals("T1")) {
                    result.put(candidate.taskId(), new ResearchTaskEvidenceEvaluator.Evaluation(
                            candidate.taskId(), "INSUFFICIENT", "缺少具体日期", "官方资料 具体日期"));
                }
                else {
                    result.put(candidate.taskId(), new ResearchTaskEvidenceEvaluator.Evaluation(
                            candidate.taskId(), "SUPPORTED", "证据满足任务标准", ""));
                }
            }
            return result;
        });

        ResearchTaskScheduler scheduler = new ResearchTaskScheduler(
                retrieval, search, queryBuilder, events, evidenceEvaluator, 2);
        List<ResearchTask> tasks = List.of(
                new ResearchTask("T1", "find fact", "WEB", List.of(), "find the date"),
                new ResearchTask("T2", "verify fact", "WEB", List.of("T1"), "verify the date"));

        List<ResearchTaskScheduler.ResearchFinding> findings =
                scheduler.execute(tasks, "thread", "turn");

        assertEquals(List.of("SUPPORTED", "SUPPORTED"), findings.stream()
                .map(ResearchTaskScheduler.ResearchFinding::evidenceStatus).toList());
        verify(search).search("find fact");
        verify(search).search("官方资料 具体日期");
        verify(search).search("dependent query");
        verify(queryBuilder, times(1)).build(eq(tasks.get(1)), anyList(), anyString(), anyString());
        scheduler.shutdown();
    }

    @Test
    void retriesAFailedToolOnceWithTheOriginalQuery() {
        HybridRetrievalService retrieval = mock(HybridRetrievalService.class);
        AiSearchService search = mock(AiSearchService.class);
        ResearchTaskQueryBuilder queryBuilder = mock(ResearchTaskQueryBuilder.class);
        ConversationEventStore events = mock(ConversationEventStore.class);
        ResearchTaskEvidenceEvaluator evidenceEvaluator = supportedEvaluator();
        when(retrieval.search("flaky query"))
                .thenThrow(new IllegalStateException("temporary database error"))
                .thenReturn(new HybridRetrievalService.RetrievalResult(List.of(new HybridRetrievalService.RetrievalHit(
                        "hit-1", "usable evidence", "parent-1", "title", "usable evidence",
                        Map.of(), 1.0, List.of("DENSE"))), Map.of()));

        ResearchTaskScheduler scheduler = new ResearchTaskScheduler(
                retrieval, search, queryBuilder, events, evidenceEvaluator, 2);

        List<ResearchTaskScheduler.ResearchFinding> findings = scheduler.execute(List.of(
                new ResearchTask("T1", "flaky query", "LOCAL_DATA", List.of(), "find evidence")),
                "thread", "turn");

        assertEquals("SUCCEEDED", findings.get(0).status());
        assertEquals("SUPPORTED", findings.get(0).evidenceStatus());
        assertEquals(2, findings.get(0).localCallCount());
        assertEquals(0, findings.get(0).webCallCount());
        verify(retrieval, times(2)).search("flaky query");
        scheduler.shutdown();
    }

    @Test
    void sharedToolBudgetStopsTheSecondHalfOfABothTask() {
        HybridRetrievalService retrieval = mock(HybridRetrievalService.class);
        AiSearchService search = mock(AiSearchService.class);
        ResearchTaskQueryBuilder queryBuilder = mock(ResearchTaskQueryBuilder.class);
        ConversationEventStore events = mock(ConversationEventStore.class);
        when(retrieval.search("combined")).thenReturn(new HybridRetrievalService.RetrievalResult(List.of(
                new HybridRetrievalService.RetrievalHit(
                        "hit-1", "local evidence", "parent-1", "title", "local evidence",
                        Map.of(), 1.0, List.of("DENSE"))), Map.of()));

        ResearchTaskScheduler scheduler = new ResearchTaskScheduler(
                retrieval, search, queryBuilder, events, supportedEvaluator(),
                2, 0, 1);
        try {
            List<ResearchTaskScheduler.ResearchFinding> findings = scheduler.execute(List.of(
                    new ResearchTask("T1", "combined", "BOTH", List.of(), "both sources")),
                    "thread", "turn");

            ResearchTaskScheduler.ResearchFinding finding = findings.get(0);
            assertEquals("PARTIAL", finding.status());
            assertEquals(1, finding.localCallCount());
            assertEquals(0, finding.webCallCount());
            assertTrue(finding.error().contains("工具调用预算已用尽"));
            verify(retrieval).search("combined");
            verifyNoInteractions(search);
        }
        finally {
            scheduler.shutdown();
        }
    }

    private ResearchTaskEvidenceEvaluator supportedEvaluator() {
        ResearchTaskEvidenceEvaluator evaluator = mock(ResearchTaskEvidenceEvaluator.class);
        when(evaluator.evaluate(anyList(), anyString(), anyString())).thenAnswer(invocation -> {
            List<ResearchTaskScheduler.ResearchFinding> candidates = invocation.getArgument(0);
            Map<String, ResearchTaskEvidenceEvaluator.Evaluation> result = new LinkedHashMap<>();
            for (ResearchTaskScheduler.ResearchFinding candidate : candidates) {
                result.put(candidate.taskId(), new ResearchTaskEvidenceEvaluator.Evaluation(
                        candidate.taskId(), "SUPPORTED", "证据直接满足任务标准", ""));
            }
            return result;
        });
        return evaluator;
    }

    @Test
    void repairsPredecessorAndResumesItsChainWithoutRepeatingSupportedTasks() {
        HybridRetrievalService retrieval = mock(HybridRetrievalService.class);
        AiSearchService search = mock(AiSearchService.class);
        ResearchTaskQueryBuilder queryBuilder = mock(ResearchTaskQueryBuilder.class);
        var tasks = List.of(
                new ResearchTask("T1", "local question", "LOCAL_DATA", List.of(), "find fact"),
                new ResearchTask("T2", "dependent", "WEB", List.of("T1"), "verify fact"),
                new ResearchTask("T3", "last", "WEB", List.of("T2"), "verify consequence"),
                new ResearchTask("T4", "independent", "WEB", List.of(), "unrelated fact"));
        var previous = List.of(
                prior(tasks.get(0), "SUCCEEDED", "INSUFFICIENT"),
                prior(tasks.get(1), "SKIPPED", "NOT_EVALUATED"),
                prior(tasks.get(2), "SKIPPED", "NOT_EVALUATED"),
                prior(tasks.get(3), "SUCCEEDED", "SUPPORTED"));
        when(retrieval.search("specific local fact")).thenReturn(new HybridRetrievalService.RetrievalResult(List.of(
                new HybridRetrievalService.RetrievalHit("id", "repaired fact", "parent", "title",
                        "repaired fact", Map.of(), 1.0, List.of("DENSE"))), Map.of()));
        when(search.search(anyString())).thenReturn(new AiSearchService.AiSearchResult("answer", List.of(
                AiSearchService.WebSource.verified("official", "https://example.org",
                        "search snippet", "", "fetched evidence"))));
        when(queryBuilder.build(any(), anyList(), anyString(), anyString())).thenAnswer(invocation -> {
            ResearchTask task = invocation.getArgument(0);
            List<ResearchTaskScheduler.ResearchFinding> predecessors = invocation.getArgument(1);
            assertEquals("SUPPORTED", predecessors.get(0).evidenceStatus());
            if (task.id().equals("T2")) {
                assertEquals("repaired fact", predecessors.get(0).localEvidence().get(0).text());
            }
            return "refined " + task.id();
        });
        var scheduler = new ResearchTaskScheduler(retrieval, search, queryBuilder,
                mock(ConversationEventStore.class), supportedEvaluator(), 2);
        try {
            var findings = scheduler.repair(tasks, previous,
                    List.of(new ResearchTaskScheduler.TaskRepair("T1", "specific local fact")), "thread", "turn");
            assertEquals(List.of("SUPPORTED", "SUPPORTED", "SUPPORTED", "SUPPORTED"),
                    findings.stream().map(ResearchTaskScheduler.ResearchFinding::evidenceStatus).toList());
            org.junit.jupiter.api.Assertions.assertSame(previous.get(3), findings.get(3));
            verify(retrieval, times(1)).search(anyString());
            verify(search, times(2)).search(anyString());
            verify(search).search("refined T2");
            verify(search).search("refined T3");
        }
        finally {
            scheduler.shutdown();
        }
    }

    @Test
    void unsuccessfulRepairStopsAfterOneAttemptAndKeepsDependentSkipped() {
        HybridRetrievalService retrieval = mock(HybridRetrievalService.class);
        AiSearchService search = mock(AiSearchService.class);
        ResearchTaskQueryBuilder queryBuilder = mock(ResearchTaskQueryBuilder.class);
        ResearchTaskEvidenceEvaluator evaluator = mock(ResearchTaskEvidenceEvaluator.class);
        var tasks = List.of(
                new ResearchTask("T1", "original", "LOCAL_DATA", List.of(), "find fact"),
                new ResearchTask("T2", "dependent", "WEB", List.of("T1"), "verify fact"));
        var previous = List.of(prior(tasks.get(0), "SUCCEEDED", "INSUFFICIENT"),
                prior(tasks.get(1), "SKIPPED", "NOT_EVALUATED"));
        when(retrieval.search(anyString())).thenReturn(new HybridRetrievalService.RetrievalResult(List.of(), Map.of()));
        var scheduler = new ResearchTaskScheduler(retrieval, search, queryBuilder,
                mock(ConversationEventStore.class), evaluator, 2);
        try {
            var findings = scheduler.repair(tasks, previous,
                    List.of(new ResearchTaskScheduler.TaskRepair("T1", "specific fact")), "thread", "turn");
            assertEquals("INSUFFICIENT", findings.get(0).evidenceStatus());
            assertEquals("SKIPPED", findings.get(1).status());
            verify(retrieval, times(1)).search("specific fact");
            verifyNoInteractions(search, queryBuilder, evaluator);
        }
        finally {
            scheduler.shutdown();
        }
    }

    @Test
    void repairReevaluatesOldAndNewEvidenceAndPreservesConflict() {
        AiSearchService search = mock(AiSearchService.class);
        ResearchTaskQueryBuilder queryBuilder = mock(ResearchTaskQueryBuilder.class);
        ResearchTaskEvidenceEvaluator evaluator = mock(ResearchTaskEvidenceEvaluator.class);
        var tasks = List.of(
                new ResearchTask("T1", "original", "WEB", List.of(), "find date"),
                new ResearchTask("T2", "dependent", "WEB", List.of("T1"), "verify date"));
        var oldFinding = new ResearchTaskScheduler.ResearchFinding("T1", "original", "WEB", List.of(),
                "find date", "SUCCEEDED", "CONFLICT", "dates conflict", List.of(), "old answer", List.of(
                        AiSearchService.WebSource.verified("old", "https://example.org/old",
                                "search snippet", "", "date 2020")), "");
        when(search.search("official date")).thenReturn(new AiSearchService.AiSearchResult("new answer", List.of(
                AiSearchService.WebSource.verified("new", "https://example.org/new",
                        "search snippet", "", "date 2021"))));
        when(evaluator.evaluate(anyList(), anyString(), anyString())).thenAnswer(invocation -> {
            List<ResearchTaskScheduler.ResearchFinding> candidates = invocation.getArgument(0);
            assertEquals(2, candidates.get(0).webEvidence().size());
            assertEquals("https://example.org/new", candidates.get(0).webEvidence().get(0).url());
            return Map.of("T1", new ResearchTaskEvidenceEvaluator.Evaluation(
                    "T1", "CONFLICT", "仍有日期冲突", "another query"));
        });
        var scheduler = new ResearchTaskScheduler(mock(HybridRetrievalService.class), search, queryBuilder,
                mock(ConversationEventStore.class), evaluator, 2);
        try {
            var findings = scheduler.repair(tasks,
                    List.of(oldFinding, prior(tasks.get(1), "SKIPPED", "NOT_EVALUATED")),
                    List.of(new ResearchTaskScheduler.TaskRepair("T1", "official date")), "thread", "turn");
            assertEquals("CONFLICT", findings.get(0).evidenceStatus());
            assertEquals("SKIPPED", findings.get(1).status());
            verify(search, times(1)).search(anyString());
            verifyNoInteractions(queryBuilder);
        }
        finally {
            scheduler.shutdown();
        }
    }

    @Test
    void filtersInvalidOrBlockedRepairTargetsAndDeduplicatesRequests() {
        var tasks = List.of(
                new ResearchTask("T1", "original", "WEB", List.of(), "fact"),
                new ResearchTask("T2", "dependent", "WEB", List.of("T1"), "fact"),
                new ResearchTask("T3", "supported", "WEB", List.of(), "fact"));
        var findings = List.of(prior(tasks.get(0), "SUCCEEDED", "INSUFFICIENT"),
                prior(tasks.get(1), "SKIPPED", "NOT_EVALUATED"),
                prior(tasks.get(2), "SUCCEEDED", "SUPPORTED"));
        var repairs = ResearchTaskScheduler.eligibleRepairs(findings, List.of(
                new ResearchTaskScheduler.TaskRepair("T1", "original"),
                new ResearchTaskScheduler.TaskRepair("unknown", "query"),
                new ResearchTaskScheduler.TaskRepair("T2", "query"),
                new ResearchTaskScheduler.TaskRepair("T3", "query"),
                new ResearchTaskScheduler.TaskRepair("T1", "specific fact"),
                new ResearchTaskScheduler.TaskRepair("T1", "duplicate")));
        assertEquals(List.of(new ResearchTaskScheduler.TaskRepair("T1", "specific fact")), repairs);
    }

    private ResearchTaskScheduler.ResearchFinding prior(ResearchTask task, String status, String evidenceStatus) {
        return new ResearchTaskScheduler.ResearchFinding(task.id(), task.question(), task.source(),
                task.dependsOn(), task.successCriteria(), status, evidenceStatus, "gap",
                List.of(), "", List.of(), "");
    }
}
