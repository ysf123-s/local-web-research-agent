package com.dataresearch.agent.evaluation;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EvalReportsTest {

    @TempDir
    Path dir;

    private final ObjectMapper mapper = new ObjectMapper();
    private final EvalCaseSet.EvalCase twoFacts = new EvalCaseSet.EvalCase("case", "web", "问题", List.of("WEB"), "",
            List.of(new EvalCaseSet.Fact("F1", "一"), new EvalCaseSet.Fact("F2", "二")), List.of(), false, List.of(),
            List.of(), "");
    private final RunOutcome answered = new RunOutcome("WEB", "SIMPLE", "SUCCESS", "", "", 0, 0, 0, 0, 2, "回答 [1]",
            List.of(new RunOutcome.ClaimRecord("结论", List.of("W-1"), List.of(), true)),
            List.of(new RunOutcome.SourceRecord("W-1", "WEB", "t", "https://example.org")), List.of(), List.of(), 0, 0, 0);
    private final RunOutcome failed = new RunOutcome("WEB", "DEEP", "FAILED", "规划失败", "", 0, 0, 0, 0, 0, "",
            List.of(), List.of(), List.of(), List.of(), 0, 0, 0);

    @Test
    void factCoverageCountsFailedRunsAsZeroButLeavesOutJudgeFailures() {
        List<RunRecord> records = List.of(
                record("a", List.of(), CaseScore.score(twoFacts, answered, null, verdict("COVERED", "COVERED")), 10_000),
                record("b", List.of(), CaseScore.score(twoFacts, failed, null, null), 30_000),
                record("c", List.of(), CaseScore.score(twoFacts, answered, null, JudgeVerdict.failure("x", 2, 0, 0)), 20_000));

        EvalSummary.Metrics metrics = EvalSummary.of(records).overall();

        assertEquals(3, metrics.runs());
        assertEquals(1, metrics.passed());
        assertEquals(4, metrics.requiredFacts());
        assertEquals(2, metrics.coveredFacts());
        assertEquals(1, metrics.judgeFailures());
        assertEquals(1, metrics.judgedClaims());
        assertEquals(20_000, metrics.medianMillis());
        assertEquals(30_000, metrics.p90Millis());
        assertEquals("2/4（50.0%）", EvalReports.ratio(metrics.coveredFacts(), metrics.requiredFacts()));
        assertEquals("-", EvalReports.ratio(0, 0));
        assertEquals(Map.of("EXECUTION_FAILED", 1, "JUDGE_FAILED", 1), EvalSummary.of(records).primaryFailures());
    }

    @Test
    void comparisonListsFixedAndRegressedCasesAndTheBadCase() throws IOException {
        Path baseline = dir.resolve("baseline");
        Path fixed = dir.resolve("final");
        writeRun(baseline, "agent-baseline", "fp-1", List.of(
                record("bad-latest", List.of("bad-case"), CaseScore.score(twoFacts, answered, null, verdict("COVERED", "MISSING")), 1000),
                record("steady", List.of(), CaseScore.score(twoFacts, answered, null, verdict("COVERED", "COVERED")), 1000)));
        writeRun(fixed, "agent-final", "fp-2", List.of(
                record("bad-latest", List.of("bad-case"), CaseScore.score(twoFacts, answered, null, verdict("COVERED", "COVERED")), 1000),
                record("steady", List.of(), CaseScore.score(twoFacts, answered, null, verdict("COVERED", "CONTRADICTED")), 1000)));

        EvalReports.writeComparison(List.of(baseline, fixed), dir, mapper);

        String report = Files.readString(dir.resolve(EvalReports.COMPARISON_FILE), StandardCharsets.UTF_8);
        assertTrue(report.contains("题集指纹不同"), report);
        assertTrue(report.contains("| 通过率 | 1/2（50.0%） | 1/2（50.0%） |"), report);
        assertTrue(report.contains("- 由未通过变为通过：bad-latest"), report);
        assertTrue(report.contains("- 由通过变为未通过：steady"), report);
        assertTrue(report.contains("## 坏例"), report);
        assertTrue(report.contains("| bad-latest | 未通过（MISSING_FACT），事实 1/2 | 通过，事实 2/2 |"), report);
        assertTrue(Files.exists(dir.resolve(EvalReports.COMPARISON_JSON)));
        assertThrows(IllegalArgumentException.class, () -> EvalReports.writeComparison(List.of(baseline), dir, mapper));
    }

    @Test
    void readingResultsSkipsATruncatedLastLineAndKeepsTheLatestDuplicate() throws IOException {
        RunRecord first = record("a", List.of(), CaseScore.score(twoFacts, answered, null, verdict("MISSING", "MISSING")), 1);
        RunRecord again = record("a", List.of(), CaseScore.score(twoFacts, answered, null, verdict("COVERED", "COVERED")), 2);
        EvalReports.append(dir, first, mapper);
        EvalReports.append(dir, again, mapper);
        Files.writeString(dir.resolve(EvalReports.RESULTS_FILE), "{\"runId\":\"r\",\"ca", StandardCharsets.UTF_8,
                java.nio.file.StandardOpenOption.APPEND);

        List<RunRecord> records = EvalReports.readResults(dir, mapper);

        assertEquals(1, records.size());
        assertTrue(records.get(0).score().pass());
        Files.writeString(dir.resolve(EvalReports.RESULTS_FILE), "broken\n" + mapper.writeValueAsString(first) + "\n",
                StandardCharsets.UTF_8);
        assertThrows(IllegalStateException.class, () -> EvalReports.readResults(dir, mapper));
    }

    private void writeRun(Path runDir, String variant, String fingerprint, List<RunRecord> records) {
        EvalReports.writeRunInfo(runDir, new RunRecord.RunInfo("run-" + variant, variant, 1, "2026-11-21", fingerprint,
                "2026-11-21T00:00:00Z", 1, List.of(), Map.of("research.execution.task-mode", "agent")), mapper);
        records.forEach(record -> EvalReports.append(runDir, record, mapper));
    }

    private RunRecord record(String caseId, List<String> tags, CaseScore score, long millis) {
        return new RunRecord("run", "variant", caseId, "web", tags, 1, "thread-" + caseId, "turn", "2026-11-21T00:00:00Z",
                millis, null, answered, TraceMetrics.EMPTY, null, score);
    }

    private JudgeVerdict verdict(String first, String second) {
        return new JudgeVerdict(List.of(new JudgeVerdict.FactVerdict("F1", first, ""),
                new JudgeVerdict.FactVerdict("F2", second, "")),
                List.of(new JudgeVerdict.ClaimVerdict(1, "SUPPORTED", "")), List.of(), false, "", "", 1, 0, 0);
    }
}
