package com.dataresearch.agent.evaluation;

import com.dataresearch.agent.service.AiSearchService;
import com.dataresearch.agent.service.AnswerCitations;
import com.dataresearch.agent.service.ResearchTaskScheduler;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 从研究接口的返回值取出评测要用的部分。evidence 只保存回答实际引用的资料原文，供裁判核对结论；
 * 与 FinalAnswerNode 相同，可引用资料来自 web_evidence 与 retrieval_hits。
 */
public record RunOutcome(String route, String researchMode, String executionStatus, String executionError,
        String researchTaskStatus, int tasksCompleted, int tasksSupported, int tasksUnresolved,
        int repairAttempts, int toolCallCount, String answer, List<ClaimRecord> claims,
        List<SourceRecord> sources, List<EvidenceRecord> evidence, List<FindingRecord> unresolved,
        int unsupportedClaims, int invalidCitations, int mismatchedCitations) {

    public RunOutcome {
        route = text(route);
        researchMode = text(researchMode);
        executionStatus = text(executionStatus);
        executionError = text(executionError);
        researchTaskStatus = text(researchTaskStatus);
        answer = text(answer);
        claims = claims == null ? List.of() : List.copyOf(claims);
        sources = sources == null ? List.of() : List.copyOf(sources);
        evidence = evidence == null ? List.of() : List.copyOf(evidence);
        unresolved = unresolved == null ? List.of() : List.copyOf(unresolved);
    }

    /** supported 表示至少一个引用编号能对应到本轮可读资料（引用可用，不等于语义上被支持）。 */
    public record ClaimRecord(String text, List<String> evidenceIds, List<String> invalidEvidenceIds,
            boolean supported) {
        public ClaimRecord {
            evidenceIds = evidenceIds == null ? List.of() : List.copyOf(evidenceIds);
            invalidEvidenceIds = invalidEvidenceIds == null ? List.of() : List.copyOf(invalidEvidenceIds);
        }
    }

    public record SourceRecord(String id, String kind, String title, String url) {
    }

    public record EvidenceRecord(String id, String kind, String title, String url, String text) {
    }

    /** readableEvidence：该任务找到的可读资料条数；大于 0 却没通过验收，说明资料被验收拒绝，而不是没找到。 */
    public record FindingRecord(String taskId, String evidenceStatus, String evidenceGap, int readableEvidence) {
    }

    public boolean answered() {
        return !answer.isBlank() && ("SUCCESS".equals(executionStatus) || "PARTIAL".equals(executionStatus));
    }

    public static RunOutcome from(Map<String, Object> response, ObjectMapper mapper) {
        List<ClaimRecord> claims = new ArrayList<>();
        for (Object value : list(response.get("answer_claims"))) {
            AnswerCitations.CheckedClaim claim = mapper.convertValue(value, AnswerCitations.CheckedClaim.class);
            if (claim == null) continue;
            claims.add(new ClaimRecord(text(claim.text()), claim.evidenceIds(), claim.invalidEvidenceIds(),
                    claim.supported()));
        }
        List<SourceRecord> sources = new ArrayList<>();
        for (Object value : list(response.get("answer_sources"))) {
            AnswerCitations.SourceRef source = mapper.convertValue(value, AnswerCitations.SourceRef.class);
            if (source == null) continue;
            sources.add(new SourceRecord(text(source.id()), text(source.kind()), text(source.title()),
                    text(source.url())));
        }
        Map<String, AnswerCitations.SourceRef> citable = new LinkedHashMap<>();
        for (AnswerCitations.SourceRef ref : AnswerCitations.citableSources(
                response.get("web_evidence"), response.get("retrieval_hits"), mapper)) {
            citable.putIfAbsent(key(ref.id()), ref);
        }
        Set<String> cited = new LinkedHashSet<>();
        claims.forEach(claim -> cited.addAll(claim.evidenceIds()));
        List<EvidenceRecord> evidence = new ArrayList<>();
        for (String id : cited) {
            AnswerCitations.SourceRef ref = citable.get(key(id));
            // 找不到原文时保留空文本，裁判会据此判为资料不支持，而不是静默丢掉这条引用。
            evidence.add(ref == null ? new EvidenceRecord(id, "", "", "", "")
                    : new EvidenceRecord(ref.id(), ref.kind(), text(ref.title()), text(ref.url()), ref.text()));
        }
        List<FindingRecord> unresolved = new ArrayList<>();
        for (Object value : list(response.get("unresolved_findings"))) {
            ResearchTaskScheduler.ResearchFinding finding =
                    mapper.convertValue(value, ResearchTaskScheduler.ResearchFinding.class);
            if (finding == null) continue;
            int readable = (int) finding.webEvidence().stream().filter(Objects::nonNull)
                    .filter(AiSearchService.WebSource::hasEvidence).count() + finding.localEvidence().size();
            unresolved.add(new FindingRecord(text(finding.taskId()), finding.evidenceStatus(),
                    finding.evidenceGap(), readable));
        }
        return new RunOutcome(text(response.get("route")), text(response.get("research_mode")),
                text(response.get("execution_status")), text(response.get("execution_error")),
                text(response.get("research_task_status")), number(response.get("research_tasks_completed")),
                number(response.get("research_tasks_supported")), number(response.get("research_tasks_unresolved")),
                number(response.get("research_repair_attempts")), number(response.get("tool_call_count")),
                text(response.get("answer")), claims, sources, evidence, unresolved,
                number(response.get("answer_unsupported_claims")), number(response.get("answer_invalid_citations")),
                number(response.get("answer_mismatched_citations")));
    }

    private static List<?> list(Object value) {
        return value instanceof List<?> values ? values : List.of();
    }

    private static int number(Object value) {
        if (value instanceof Number number) return number.intValue();
        try {
            return value == null ? 0 : Integer.parseInt(String.valueOf(value).trim());
        }
        catch (NumberFormatException exception) {
            return 0;
        }
    }

    private static String key(String id) {
        return id == null ? "" : id.strip().toLowerCase(Locale.ROOT);
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }
}
