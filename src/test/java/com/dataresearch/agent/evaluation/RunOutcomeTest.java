package com.dataresearch.agent.evaluation;

import com.dataresearch.agent.service.AiSearchService;
import com.dataresearch.agent.service.AnswerCitations;
import com.dataresearch.agent.service.HybridRetrievalService;
import com.dataresearch.agent.service.ResearchTaskScheduler;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RunOutcomeTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final AiSearchService.WebSource page = AiSearchService.WebSource.verified("pgvector README",
            "https://github.com/pgvector/pgvector", "", "", "Supported index types are: HNSW, IVFFlat", "jsoup");
    private final AiSearchService.WebSource unused = new AiSearchService.WebSource("其他", "https://example.org/other",
            "未被引用的片段", "");
    private final HybridRetrievalService.RetrievalHit hit = new HybridRetrievalService.RetrievalHit("L-1",
            "消息默认保留 7 天", "P-1", "消息保留与大小限制", "单条消息最大 2 MB", Map.of("sourceId", "eval-ops"), 1.0,
            List.of("KEYWORD"));

    @Test
    void keepsAnswerCitationsAndOnlyTheCitedEvidenceText() {
        RunOutcome outcome = RunOutcome.from(response(false), mapper);

        assertEquals("WEB", outcome.route());
        assertEquals("DEEP", outcome.researchMode());
        assertEquals(3, outcome.tasksCompleted());
        assertEquals(2, outcome.claims().size());
        assertTrue(outcome.claims().get(0).supported());
        assertEquals(List.of("W-missing"), outcome.claims().get(1).invalidEvidenceIds());
        assertEquals(List.of(page.evidenceId(), "L-1"), outcome.evidence().stream().map(RunOutcome.EvidenceRecord::id).toList());
        assertEquals("Supported index types are: HNSW, IVFFlat", outcome.evidence().get(0).text());
        assertTrue(outcome.evidence().get(1).text().contains("单条消息最大 2 MB"));
        assertTrue(outcome.evidence().stream().noneMatch(record -> record.text().contains("未被引用")));
        assertEquals("https://github.com/pgvector/pgvector", outcome.sources().get(0).url());
        assertTrue(outcome.answered());
    }

    @Test
    void readsCheckpointRestoredMapsTheSameWay() {
        RunOutcome fromObjects = RunOutcome.from(response(false), mapper);
        RunOutcome fromMaps = RunOutcome.from(response(true), mapper);

        assertEquals(fromObjects, fromMaps);
    }

    @Test
    void countsReadableEvidenceOfTasksThatFailedAcceptance() {
        RunOutcome outcome = RunOutcome.from(response(true), mapper);

        RunOutcome.FindingRecord finding = outcome.unresolved().get(0);
        assertEquals("pgvector-release", finding.taskId());
        assertEquals("INSUFFICIENT", finding.evidenceStatus());
        assertEquals("未能证明截至今天仍是最新", finding.evidenceGap());
        assertEquals(1, finding.readableEvidence());
    }

    @Test
    void failedRunsAreNotAnswered() {
        RunOutcome outcome = RunOutcome.from(Map.of("execution_status", "FAILED", "answer", "",
                "execution_error", "规划失败"), mapper);

        assertFalse(outcome.answered());
        assertEquals("规划失败", outcome.executionError());
        assertTrue(outcome.claims().isEmpty());
    }

    private Map<String, Object> response(boolean asMaps) {
        var supported = new AnswerCitations.CheckedClaim("pgvector 支持 HNSW 和 IVFFlat", List.of(page.evidenceId(), "L-1"),
                List.of(), List.of(), "MATCHED", true);
        var invalid = new AnswerCitations.CheckedClaim("编造的结论", List.of(), List.of("W-missing"), List.of(),
                "NOT_CHECKED", false);
        var source = new AnswerCitations.SourceRef(page.evidenceId(), "WEB", page.title(), page.url(), page.content());
        var finding = new ResearchTaskScheduler.ResearchFinding("pgvector-release", "pgvector 最新稳定版", "WEB",
                List.of(), "版本号与日期", "SUCCEEDED", "INSUFFICIENT", "未能证明截至今天仍是最新", List.of(), "",
                List.of(page, new AiSearchService.WebSource("无链接", "", "", "")), "", 0, 2, 1);
        Map<String, Object> response = new HashMap<>();
        response.put("route", "WEB");
        response.put("research_mode", "DEEP");
        response.put("execution_status", "SUCCESS");
        response.put("research_task_status", "COMPLETED_WITH_GAPS");
        response.put("research_tasks_completed", 3);
        response.put("research_tasks_unresolved", 1L);
        response.put("tool_call_count", "7");
        response.put("answer", "pgvector 支持 HNSW 和 IVFFlat [1]");
        response.put("answer_claims", convert(List.of(supported, invalid), asMaps));
        response.put("answer_sources", convert(List.of(source), asMaps));
        response.put("web_evidence", convert(List.of(page, unused), asMaps));
        response.put("retrieval_hits", convert(List.of(hit), asMaps));
        response.put("unresolved_findings", List.of(mapper.convertValue(finding, Map.class)));
        response.put("answer_invalid_citations", 1);
        return response;
    }

    private List<?> convert(List<?> values, boolean asMaps) {
        return asMaps ? values.stream().map(value -> mapper.convertValue(value, Map.class)).toList() : values;
    }
}
