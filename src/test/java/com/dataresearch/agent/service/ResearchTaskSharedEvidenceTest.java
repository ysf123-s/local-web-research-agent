package com.dataresearch.agent.service;

import com.dataresearch.agent.Node.ResearchPlanNode.ResearchTask;
import com.dataresearch.agent.context.ConversationEventStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static com.dataresearch.agent.support.ChatResponses.of;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ResearchTaskSharedEvidenceTest {

    @Test
    void borrowsAnApiFragmentWithoutReadingAndUnlocksItsDependentTask() throws Exception {
        var fragment = new AiSearchService.WebSource("official", "https://example.org/official",
                "The official value is 25.", "");
        AiSearchService search = mock(AiSearchService.class);
        when(search.search("first")).thenReturn(new AiSearchService.AiSearchResult("", List.of(fragment)));
        when(search.search("second")).thenReturn(new AiSearchService.AiSearchResult("", List.of()));
        when(search.search("dependent query")).thenReturn(new AiSearchService.AiSearchResult("", List.of(fragment)));
        var events = mock(ConversationEventStore.class);
        var builder = mock(ChatClient.Builder.class);
        var client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        when(builder.build()).thenReturn(client);
        when(client.prompt().user(anyString()).call().chatResponse()).thenReturn(of("""
                {"evaluations":[
                  {"taskId":"T1","status":"INSUFFICIENT","reason":"自己的其他条件仍缺失","followUpQuery":""},
                  {"taskId":"T2","status":"SUPPORTED","reason":"共享片段明确给出数值","followUpQuery":"",
                   "sourceUrlsToCheck":[],"webEvidenceIdsToUse":["%s"]}
                ]}
                """.formatted(fragment.evidenceId())), of("""
                {"evaluations":[{"taskId":"T3","status":"SUPPORTED","reason":"确认依赖事实","followUpQuery":""}]}
                """));
        var mapper = new ObjectMapper();
        var evaluator = new ResearchTaskEvidenceEvaluator(builder, mapper, 1, events);
        var queryBuilder = mock(ResearchTaskQueryBuilder.class);
        when(queryBuilder.build(any(), anyList(), anyString(), anyString())).thenAnswer(invocation -> {
            List<ResearchTaskScheduler.ResearchFinding> predecessors = invocation.getArgument(1);
            assertEquals("T2", predecessors.get(0).taskId());
            assertEquals(List.of(fragment), predecessors.get(0).webEvidence());
            return "dependent query";
        });
        var checker = mock(WebSourceCheckService.class);
        var scheduler = new ResearchTaskScheduler(mock(HybridRetrievalService.class), search, queryBuilder,
                events, evaluator, 2, 0, 3, checker);
        try {
            var findings = scheduler.execute(List.of(
                    new ResearchTask("T1", "first", "WEB", List.of(), "other missing condition"),
                    new ResearchTask("T2", "second", "WEB", List.of(), "find the official value"),
                    new ResearchTask("T3", "dependent", "WEB", List.of("T2"), "verify value")), "thread", "turn");

            assertEquals(List.of("INSUFFICIENT", "SUPPORTED", "SUPPORTED"), findings.stream()
                    .map(ResearchTaskScheduler.ResearchFinding::evidenceStatus).toList());
            assertEquals(List.of(fragment), findings.get(1).webEvidence());
            assertEquals(3, findings.stream().mapToInt(f -> f.webCallCount() + f.sourceCheckCallCount()).sum());
            var restored = mapper.readValue(mapper.writeValueAsString(findings.get(1)),
                    ResearchTaskScheduler.ResearchFinding.class);
            assertEquals(fragment, restored.webEvidence().get(0));
            var answer = AnswerCitations.assemble(List.of(new AnswerCitations.Claim(fragment.snippet(),
                            List.of(fragment.evidenceId()))), "",
                    AnswerCitations.citableSources(restored.webEvidence(), List.of(), mapper));
            assertEquals(0, answer.invalidCitations());
            assertEquals(0, answer.unsupportedClaims());
            assertEquals(fragment.url(), answer.sources().get(0).url());
            verifyNoInteractions(checker);
        }
        finally {
            scheduler.shutdown();
        }
    }

    @Test
    void fetchesAnotherTasksCandidateAndKeepsTheBodyInTheBorrowingTask() {
        var source = new AiSearchService.WebSource("official", "https://example.org/official",
                "partial official fact", "");
        var other = new AiSearchService.WebSource("other", "https://example.org/other", "unrelated", "");
        var body = AiSearchService.WebSource.verified(source.title(), source.url(), source.snippet(), "",
                "Official page confirms the missing condition.");
        AiSearchService search = mock(AiSearchService.class);
        when(search.search("first")).thenReturn(new AiSearchService.AiSearchResult("", List.of(source)));
        when(search.search("second")).thenReturn(new AiSearchService.AiSearchResult("", List.of(other)));
        var evaluator = mock(ResearchTaskEvidenceEvaluator.class);
        var events = mock(ConversationEventStore.class);
        AtomicInteger calls = new AtomicInteger();
        when(evaluator.evaluate(anyList(), anyString(), anyString())).thenAnswer(invocation -> {
            if (calls.incrementAndGet() == 1) {
                return Map.of("T1", new ResearchTaskEvidenceEvaluator.Evaluation("T1", "SUPPORTED", "已有事实", ""),
                        "T2", new ResearchTaskEvidenceEvaluator.Evaluation("T2", "INSUFFICIENT", "补读条件", "",
                                List.of(source.url())));
            }
            List<ResearchTaskScheduler.ResearchFinding> findings = invocation.getArgument(0);
            assertTrue(findings.stream().filter(f -> f.taskId().equals("T2")).findFirst().orElseThrow()
                    .webEvidence().contains(body));
            return Map.of("T1", new ResearchTaskEvidenceEvaluator.Evaluation("T1", "SUPPORTED", "已有事实", ""),
                    "T2", new ResearchTaskEvidenceEvaluator.Evaluation("T2", "SUPPORTED", "正文已满足条件", ""));
        });
        WebPageFetcher fetcher = mock(WebPageFetcher.class);
        when(fetcher.fetch(eq(source), eq("second"), anyLong())).thenReturn(body);
        var checker = new WebSourceCheckService(fetcher);
        var scheduler = new ResearchTaskScheduler(mock(HybridRetrievalService.class), search,
                mock(ResearchTaskQueryBuilder.class), events, evaluator, 2, 0, 3, checker);
        try {
            var results = scheduler.execute(List.of(
                    new ResearchTask("T1", "first", "WEB", List.of(), "first fact"),
                    new ResearchTask("T2", "second", "WEB", List.of(), "missing condition")), "thread", "turn");

            assertEquals(List.of("SUPPORTED", "SUPPORTED"), results.stream()
                    .map(ResearchTaskScheduler.ResearchFinding::evidenceStatus).toList());
            assertTrue(results.get(1).webEvidence().contains(body));
            assertEquals(1, results.get(1).sourceCheckCallCount());
            assertEquals(0, results.get(0).sourceCheckCallCount());
            assertEquals(3, results.stream().mapToInt(f -> f.webCallCount() + f.sourceCheckCallCount()).sum());
            verify(fetcher, times(1)).fetch(eq(source), eq("second"), anyLong());
            verify(events).appendToolCall(eq("thread"), eq("turn"), anyString(), eq("web_source_check"),
                    eq(Map.of("taskId", "T2", "url", source.url())));
        }
        finally {
            scheduler.shutdown();
        }
    }

    @Test
    void sharedPageCheckingStillHonorsTheWholeRoundToolBudget() {
        var source = new AiSearchService.WebSource("official", "https://example.org/official", "partial", "");
        AiSearchService search = mock(AiSearchService.class);
        when(search.search("first")).thenReturn(new AiSearchService.AiSearchResult("", List.of(source)));
        when(search.search("second")).thenReturn(new AiSearchService.AiSearchResult("", List.of(
                new AiSearchService.WebSource("other", "https://example.org/other", "unrelated", ""))));
        var evaluator = mock(ResearchTaskEvidenceEvaluator.class);
        when(evaluator.evaluate(anyList(), anyString(), anyString())).thenReturn(Map.of(
                "T1", new ResearchTaskEvidenceEvaluator.Evaluation("T1", "SUPPORTED", "first", ""),
                "T2", new ResearchTaskEvidenceEvaluator.Evaluation("T2", "INSUFFICIENT", "needs page", "",
                        List.of(source.url()))));
        WebPageFetcher fetcher = mock(WebPageFetcher.class);
        var scheduler = new ResearchTaskScheduler(mock(HybridRetrievalService.class), search,
                mock(ResearchTaskQueryBuilder.class), mock(ConversationEventStore.class), evaluator,
                2, 0, 2, new WebSourceCheckService(fetcher));
        try {
            var findings = scheduler.execute(List.of(
                    new ResearchTask("T1", "first", "WEB", List.of(), "first"),
                    new ResearchTask("T2", "second", "WEB", List.of(), "second")), "thread", "turn");

            assertEquals(2, findings.stream().mapToInt(f -> f.webCallCount() + f.sourceCheckCallCount()).sum());
            assertEquals(0, findings.get(1).sourceCheckCallCount());
            assertEquals("INSUFFICIENT", findings.get(1).evidenceStatus());
            verifyNoInteractions(fetcher);
        }
        finally {
            scheduler.shutdown();
        }
    }

    @Test
    void sharedApiEvidenceIsAlsoAssociatedDuringRepair() {
        var fragment = new AiSearchService.WebSource("official", "https://example.org/official", "The value is 25.", "");
        AiSearchService search = mock(AiSearchService.class);
        when(search.search("repair first")).thenReturn(new AiSearchService.AiSearchResult("", List.of(fragment)));
        when(search.search("repair second")).thenReturn(new AiSearchService.AiSearchResult("", List.of()));
        var evaluator = mock(ResearchTaskEvidenceEvaluator.class);
        when(evaluator.evaluate(anyList(), anyString(), anyString())).thenReturn(Map.of(
                "T1", new ResearchTaskEvidenceEvaluator.Evaluation("T1", "SUPPORTED", "first", ""),
                "T2", new ResearchTaskEvidenceEvaluator.Evaluation("T2", "SUPPORTED", "borrowed", "",
                        List.of(), List.of(fragment.evidenceId()))));
        var checker = mock(WebSourceCheckService.class);
        var scheduler = new ResearchTaskScheduler(mock(HybridRetrievalService.class), search,
                mock(ResearchTaskQueryBuilder.class), mock(ConversationEventStore.class), evaluator, 2, 0, 4, checker);
        var tasks = List.of(new ResearchTask("T1", "first", "WEB", List.of(), "first fact"),
                new ResearchTask("T2", "second", "WEB", List.of(), "second fact"));
        var previous = tasks.stream().map(t -> new ResearchTaskScheduler.ResearchFinding(t.id(), t.question(),
                t.source(), List.of(), t.successCriteria(), "SUCCEEDED", "INSUFFICIENT", "missing",
                List.of(), "", List.of(), "", 0, 1, 0)).toList();
        try {
            var results = scheduler.repair(tasks, previous, List.of(
                    new ResearchTaskScheduler.TaskRepair("T1", "repair first"),
                    new ResearchTaskScheduler.TaskRepair("T2", "repair second")), "thread", "turn");

            assertEquals(List.of("SUPPORTED", "SUPPORTED"), results.stream()
                    .map(ResearchTaskScheduler.ResearchFinding::evidenceStatus).toList());
            assertEquals(List.of(fragment), results.get(1).webEvidence());
            assertEquals(4, results.stream().mapToInt(ResearchTaskScheduler.ResearchFinding::webCallCount).sum());
            verifyNoInteractions(checker);
        }
        finally {
            scheduler.shutdown();
        }
    }

    @Test
    void sharingKeepsDifferentFragmentsOfTheSameUrl() {
        var shared = new AiSearchService.WebSource("official", "https://example.org/official", "The first value is 25.", "");
        var own = new AiSearchService.WebSource("official", shared.url(), "The second value is 7.", "");
        AiSearchService search = mock(AiSearchService.class);
        when(search.search("first")).thenReturn(new AiSearchService.AiSearchResult("", List.of(shared)));
        when(search.search("second")).thenReturn(new AiSearchService.AiSearchResult("", List.of(own)));
        var evaluator = mock(ResearchTaskEvidenceEvaluator.class);
        when(evaluator.evaluate(anyList(), anyString(), anyString())).thenReturn(Map.of(
                "T1", new ResearchTaskEvidenceEvaluator.Evaluation("T1", "SUPPORTED", "first", ""),
                "T2", new ResearchTaskEvidenceEvaluator.Evaluation("T2", "SUPPORTED", "both fragments", "",
                        List.of(), List.of(shared.evidenceId(), own.evidenceId(), shared.evidenceId()))));
        var scheduler = new ResearchTaskScheduler(mock(HybridRetrievalService.class), search,
                mock(ResearchTaskQueryBuilder.class), mock(ConversationEventStore.class), evaluator, 2, 0);
        try {
            var results = scheduler.execute(List.of(
                    new ResearchTask("T1", "first", "WEB", List.of(), "first"),
                    new ResearchTask("T2", "second", "WEB", List.of(), "both")), "thread", "turn");

            assertEquals(List.of(own, shared), results.get(1).webEvidence());
        }
        finally {
            scheduler.shutdown();
        }
    }

    @Test
    void borrowingWebEvidenceDoesNotReplaceTheLocalRequirementOfABothTask() {
        var fragment = new AiSearchService.WebSource("official", "https://example.org/official", "Web fact 25.", "");
        AiSearchService search = mock(AiSearchService.class);
        when(search.search("first")).thenReturn(new AiSearchService.AiSearchResult("", List.of(fragment)));
        when(search.search("second")).thenReturn(new AiSearchService.AiSearchResult("", List.of()));
        var retrieval = mock(HybridRetrievalService.class);
        when(retrieval.search("second")).thenReturn(new HybridRetrievalService.RetrievalResult(List.of(), Map.of()));
        var evaluator = mock(ResearchTaskEvidenceEvaluator.class);
        when(evaluator.evaluate(anyList(), anyString(), anyString())).thenReturn(Map.of(
                "T1", new ResearchTaskEvidenceEvaluator.Evaluation("T1", "SUPPORTED", "first", ""),
                "T2", new ResearchTaskEvidenceEvaluator.Evaluation("T2", "SUPPORTED", "shared web", "",
                        List.of(), List.of(fragment.evidenceId()))));
        var scheduler = new ResearchTaskScheduler(retrieval, search,
                mock(ResearchTaskQueryBuilder.class), mock(ConversationEventStore.class), evaluator, 2, 0);
        try {
            var findings = scheduler.execute(List.of(
                    new ResearchTask("T1", "first", "WEB", List.of(), "first"),
                    new ResearchTask("T2", "second", "BOTH", List.of(), "needs both sources")), "thread", "turn");

            assertEquals(List.of(fragment), findings.get(1).webEvidence());
            assertEquals("INSUFFICIENT", findings.get(1).evidenceStatus());
            assertTrue(findings.get(1).evidenceGap().contains("本地"));
        }
        finally {
            scheduler.shutdown();
        }
    }

    @Test
    void failedBorrowedPageReadStillKeepsTheDonorsApiFragment() {
        var source = new AiSearchService.WebSource("official", "https://example.org/official", "partial API fact", "");
        var failed = source.failed("page unavailable");
        AiSearchService search = mock(AiSearchService.class);
        when(search.search("first")).thenReturn(new AiSearchService.AiSearchResult("", List.of(source)));
        when(search.search("second")).thenReturn(new AiSearchService.AiSearchResult("", List.of()));
        var evaluator = mock(ResearchTaskEvidenceEvaluator.class);
        AtomicInteger calls = new AtomicInteger();
        when(evaluator.evaluate(anyList(), anyString(), anyString())).thenAnswer(invocation -> {
            if (calls.incrementAndGet() == 1) {
                return Map.of("T1", new ResearchTaskEvidenceEvaluator.Evaluation("T1", "SUPPORTED", "first", ""),
                        "T2", new ResearchTaskEvidenceEvaluator.Evaluation("T2", "INSUFFICIENT", "read condition", "",
                                List.of(source.url())));
            }
            List<ResearchTaskScheduler.ResearchFinding> findings = invocation.getArgument(0);
            var borrower = findings.stream().filter(f -> f.taskId().equals("T2")).findFirst().orElseThrow();
            assertTrue(borrower.webEvidence().contains(failed));
            assertEquals(source.snippet(), borrower.webEvidence().get(0).evidenceText());
            return Map.of("T1", new ResearchTaskEvidenceEvaluator.Evaluation("T1", "SUPPORTED", "first", ""),
                    "T2", new ResearchTaskEvidenceEvaluator.Evaluation("T2", "INSUFFICIENT", "condition still missing", ""));
        });
        var fetcher = mock(WebPageFetcher.class);
        when(fetcher.fetch(eq(source), eq("second"), anyLong())).thenReturn(failed);
        var scheduler = new ResearchTaskScheduler(mock(HybridRetrievalService.class), search,
                mock(ResearchTaskQueryBuilder.class), mock(ConversationEventStore.class), evaluator,
                2, 0, 3, new WebSourceCheckService(fetcher));
        try {
            var findings = scheduler.execute(List.of(
                    new ResearchTask("T1", "first", "WEB", List.of(), "first"),
                    new ResearchTask("T2", "second", "WEB", List.of(), "condition")), "thread", "turn");

            assertEquals(List.of(failed), findings.get(1).webEvidence());
            assertTrue(findings.get(1).webEvidence().get(0).hasEvidence());
            assertEquals(1, findings.get(1).sourceCheckCallCount());
            assertTrue(findings.get(1).error().contains("page unavailable"));
            assertEquals("INSUFFICIENT", findings.get(1).evidenceStatus());
            verify(fetcher, times(1)).fetch(eq(source), eq("second"), anyLong());
        }
        finally {
            scheduler.shutdown();
        }
    }

    @Test
    void prefersTheBorrowersOwnSnippetWhenBothTasksReturnedTheSameUrl() {
        var donor = new AiSearchService.WebSource("official", "https://example.org/official", "Donor fact 25.", "");
        var own = new AiSearchService.WebSource("official", donor.url(), "Borrower fact 7.", "");
        AiSearchService search = mock(AiSearchService.class);
        when(search.search("first")).thenReturn(new AiSearchService.AiSearchResult("", List.of(donor)));
        when(search.search("second")).thenReturn(new AiSearchService.AiSearchResult("", List.of(own)));
        var evaluator = mock(ResearchTaskEvidenceEvaluator.class);
        when(evaluator.evaluate(anyList(), anyString(), anyString())).thenReturn(Map.of(
                        "T1", new ResearchTaskEvidenceEvaluator.Evaluation("T1", "SUPPORTED", "first", ""),
                        "T2", new ResearchTaskEvidenceEvaluator.Evaluation("T2", "INSUFFICIENT", "read condition", "",
                                List.of(own.url()))), Map.of(
                        "T1", new ResearchTaskEvidenceEvaluator.Evaluation("T1", "SUPPORTED", "first", ""),
                        "T2", new ResearchTaskEvidenceEvaluator.Evaluation("T2", "INSUFFICIENT", "missing", "")));
        var fetcher = mock(WebPageFetcher.class);
        when(fetcher.fetch(any(), eq("second"), anyLong())).thenAnswer(invocation ->
                ((AiSearchService.WebSource) invocation.getArgument(0)).failed("page unavailable"));
        var scheduler = new ResearchTaskScheduler(mock(HybridRetrievalService.class), search,
                mock(ResearchTaskQueryBuilder.class), mock(ConversationEventStore.class), evaluator,
                2, 0, 3, new WebSourceCheckService(fetcher));
        try {
            var findings = scheduler.execute(List.of(
                    new ResearchTask("T1", "first", "WEB", List.of(), "first"),
                    new ResearchTask("T2", "second", "WEB", List.of(), "condition")), "thread", "turn");

            assertEquals(own.snippet(), findings.get(1).webEvidence().get(0).snippet());
            assertEquals(List.of(donor), findings.get(0).webEvidence());
            verify(fetcher).fetch(eq(own), eq("second"), anyLong());
        }
        finally {
            scheduler.shutdown();
        }
    }
}
