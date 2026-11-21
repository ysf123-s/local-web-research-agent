package com.dataresearch.agent.service;

import com.dataresearch.agent.Node.ResearchPlanNode.ResearchTask;
import com.dataresearch.agent.context.ConversationEventStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;

import java.util.List;
import java.util.Map;

import static com.dataresearch.agent.support.ChatResponses.of;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 部分通过验收：验收确认的那部分资料保留在任务上，最终回答可以引用；缺口仍按未解决处理。 */
class ResearchTaskPartialEvidenceTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void keepsOnlyTheTasksOwnConfirmedEvidenceAndNothingForSupportedTasks() throws Exception {
        var indexes = new AiSearchService.WebSource("README", "https://github.com/pgvector/pgvector",
                "Supported index types are: HNSW, IVFFlat", "");
        var other = new AiSearchService.WebSource("Milvus", "https://milvus.io/docs/index.md", "HNSW, DISKANN", "");
        AiSearchService search = mock(AiSearchService.class);
        when(search.search("pgvector")).thenReturn(new AiSearchService.AiSearchResult("", List.of(indexes)));
        when(search.search("milvus")).thenReturn(new AiSearchService.AiSearchResult("", List.of(other)));
        var evaluator = mock(ResearchTaskEvidenceEvaluator.class);
        when(evaluator.evaluate(anyList(), anyString(), anyString())).thenReturn(Map.of(
                "T1", new ResearchTaskEvidenceEvaluator.Evaluation("T1", "INSUFFICIENT", "已确认索引类型，缺发布日期", "",
                        List.of(), List.of(), List.of(indexes.evidenceId(), other.evidenceId(), "W-invented")),
                "T2", new ResearchTaskEvidenceEvaluator.Evaluation("T2", "SUPPORTED", "齐全", "",
                        List.of(), List.of(), List.of(other.evidenceId()))));
        var scheduler = new ResearchTaskScheduler(mock(HybridRetrievalService.class), search,
                mock(ResearchTaskQueryBuilder.class), mock(ConversationEventStore.class), evaluator, 2, 0);
        try {
            var findings = scheduler.execute(List.of(
                    new ResearchTask("T1", "pgvector", "WEB", List.of(), "version, date, indexes"),
                    new ResearchTask("T2", "milvus", "WEB", List.of(), "indexes")), "thread", "turn");

            assertEquals("INSUFFICIENT", findings.get(0).evidenceStatus());
            assertEquals(List.of(indexes.evidenceId()), findings.get(0).confirmedEvidenceIds());
            assertEquals(List.of(), findings.get(1).confirmedEvidenceIds());
            var restored = mapper.readValue(mapper.writeValueAsString(findings.get(0)),
                    ResearchTaskScheduler.ResearchFinding.class);
            assertEquals(List.of(indexes.evidenceId()), restored.confirmedEvidenceIds());
        }
        finally {
            scheduler.shutdown();
        }
    }

    @Test
    void checkpointsSavedBeforeTheFieldExistedRestoreWithNoConfirmedEvidence() throws Exception {
        String saved = """
                {"taskId":"T1","question":"q","source":"WEB","dependsOn":[],"successCriteria":"c",
                 "status":"SUCCEEDED","evidenceStatus":"INSUFFICIENT","evidenceGap":"gap","localEvidence":[],
                 "webAnswer":"","webEvidence":[],"error":"","localCallCount":0,"webCallCount":1,
                 "sourceCheckCallCount":0}
                """;

        var finding = mapper.readValue(saved, ResearchTaskScheduler.ResearchFinding.class);

        assertEquals(List.of(), finding.confirmedEvidenceIds());
        assertEquals("", EvidenceProjection.unresolvedFindings(List.of(finding), mapper).get(0)
                .get("confirmedEvidenceIds"));
    }

    @Test
    void evaluatorRejectsConfirmedIdsOutsideTheShownEvidenceAndRetries() {
        var shown = new AiSearchService.WebSource("README", "https://github.com/pgvector/pgvector",
                "Supported index types are: HNSW, IVFFlat", "");
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        ChatClient client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        when(builder.build()).thenReturn(client);
        when(client.prompt().user(anyString()).call().chatResponse()).thenReturn(of("""
                {"evaluations":[{"taskId":"T1","status":"INSUFFICIENT","reason":"缺日期","followUpQuery":"",
                  "sourceUrlsToCheck":[],"webEvidenceIdsToUse":[],"confirmedEvidenceIds":["W-hidden"]}]}
                """), of("""
                {"evaluations":[{"taskId":"T1","status":"INSUFFICIENT","reason":"已确认索引类型，缺日期","followUpQuery":"",
                  "sourceUrlsToCheck":[],"webEvidenceIdsToUse":[],"confirmedEvidenceIds":["%s"]}]}
                """.formatted(shown.evidenceId())));
        clearInvocations(client.prompt());
        var evaluator = new ResearchTaskEvidenceEvaluator(builder, mapper, 2, mock(ConversationEventStore.class));

        var result = evaluator.evaluate(List.of(webFinding("T1", "WEB", shown)), "thread", "turn");

        assertEquals(List.of(shown.evidenceId()), result.get("T1").confirmedEvidenceIds());
        ArgumentCaptor<String> prompts = ArgumentCaptor.forClass(String.class);
        verify(client.prompt(), times(2)).user(prompts.capture());
        assertTrue(prompts.getAllValues().get(0).contains("confirmedEvidenceIds"));
        assertTrue(prompts.getAllValues().get(1).contains("W-hidden"));
    }

    @Test
    void localDataTasksMayConfirmOnlyLocalEvidenceAndSupportedTasksAreNotChecked() {
        var hit = new HybridRetrievalService.RetrievalHit("L-1", "消息默认保留 7 天", "P-1", "运维手册", "", Map.of(),
                1.0, List.of("KEYWORD"));
        var web = new AiSearchService.WebSource("web", "https://example.org", "web fact", "");
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        ChatClient client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        when(builder.build()).thenReturn(client);
        when(client.prompt().user(anyString()).call().chatResponse()).thenReturn(of("""
                {"evaluations":[
                  {"taskId":"L","status":"INSUFFICIENT","reason":"缺大小上限","followUpQuery":"","sourceUrlsToCheck":[],
                   "webEvidenceIdsToUse":[],"confirmedEvidenceIds":["L-1"]},
                  {"taskId":"W","status":"SUPPORTED","reason":"齐全","followUpQuery":"","sourceUrlsToCheck":[],
                   "webEvidenceIdsToUse":[],"confirmedEvidenceIds":["anything"]}]}
                """), of("""
                {"evaluations":[
                  {"taskId":"L","status":"INSUFFICIENT","reason":"缺大小上限","followUpQuery":"","sourceUrlsToCheck":[],
                   "webEvidenceIdsToUse":[],"confirmedEvidenceIds":["%s"]},
                  {"taskId":"W","status":"SUPPORTED","reason":"齐全","followUpQuery":"","sourceUrlsToCheck":[],
                   "webEvidenceIdsToUse":[],"confirmedEvidenceIds":[]}]}
                """.formatted(web.evidenceId())));
        var evaluator = new ResearchTaskEvidenceEvaluator(builder, mapper, 1, mock(ConversationEventStore.class));
        var local = new ResearchTaskScheduler.ResearchFinding("L", "保留期和大小", "LOCAL_DATA", List.of(), "两项",
                "SUCCEEDED", "PRESENT", "", List.of(hit), "", List.of(), "", 1, 0, 0);

        var result = evaluator.evaluate(List.of(local, webFinding("W", "WEB", web)), "thread", "turn");

        assertEquals(List.of("L-1"), result.get("L").confirmedEvidenceIds());
        assertEquals("SUPPORTED", result.get("W").status());
        var rejected = org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> evaluator.evaluate(List.of(local, webFinding("W", "WEB", web)), "thread", "turn"));
        assertTrue(rejected.getCause().getMessage().contains("confirmedEvidenceIds"), rejected.getCause().getMessage());
    }

    private ResearchTaskScheduler.ResearchFinding webFinding(String id, String source, AiSearchService.WebSource web) {
        return new ResearchTaskScheduler.ResearchFinding(id, "question", source, List.of(), "criteria",
                "SUCCEEDED", "PRESENT", "", List.of(), "", List.of(web), "", 0, 1, 0);
    }
}
