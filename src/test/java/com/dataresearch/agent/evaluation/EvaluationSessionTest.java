package com.dataresearch.agent.evaluation;

import com.dataresearch.agent.context.ConversationEventStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EvaluationSessionTest {

    @TempDir
    Path dir;

    private final ObjectMapper mapper = new ObjectMapper();
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-21T08:00:00Z"), ZoneOffset.UTC);
    private final EvalCaseSet.EvalCase caseA = new EvalCaseSet.EvalCase("case-a", "web", "问题A", List.of("WEB"), "",
            List.of(new EvalCaseSet.Fact("F1", "事实A")), List.of(), false, List.of(), List.of("simple"), "");
    private final EvalCaseSet.EvalCase caseB = new EvalCaseSet.EvalCase("case-b", "local", "问题B",
            List.of("LOCAL_DATA"), "", List.of(new EvalCaseSet.Fact("F1", "事实B")), List.of(), false, List.of(),
            List.of("local-notes"), "");
    private final EvalCases.Loaded loaded = loaded("fp-1");
    private final FakeExecutor executor = new FakeExecutor();
    private final List<String> indexed = new ArrayList<>();

    @Test
    void runsEveryCaseInItsOwnThreadAndWritesTheReports() throws IOException {
        FakeJudge judge = new FakeJudge("COVERED");

        EvalSummary summary = session(settings("", 1, List.of()), judge).run(dir);

        String runId = "agent-low-20261121-080000";
        assertEquals(List.of("eval-" + runId + "-case-a-r1", "eval-" + runId + "-case-b-r1"), executor.threads);
        assertEquals(List.of("eval-doc"), indexed);
        assertEquals(2, summary.overall().passed());
        assertEquals(2, Files.readAllLines(dir.resolve(EvalReports.RESULTS_FILE)).size());
        RunRecord.RunInfo info = EvalReports.readRunInfo(dir, mapper).orElseThrow();
        assertEquals(runId, info.runId());
        assertEquals("fp-1", info.fingerprint());
        assertEquals("agent", info.settings().get("research.execution.task-mode"));
        RunRecord first = EvalReports.readResults(dir, mapper).get(0);
        assertEquals(2, first.trace().llmCalls());
        assertEquals(4100, first.trace().promptTokens());
        String report = Files.readString(dir.resolve(EvalReports.REPORT_FILE), StandardCharsets.UTF_8);
        assertTrue(report.contains("# 端到端评测报告：agent-low"));
        assertTrue(report.contains("| case-b | 1 | LOCAL_DATA |"));
        assertTrue(Files.exists(dir.resolve(EvalReports.SUMMARY_FILE)));
    }

    @Test
    void resumesAfterACrashWithoutRerunningFinishedCasesOrReusingThePartialThread() throws IOException {
        session(settings("run-1", 1, List.of()), new FakeJudge("COVERED")).run(dir);
        Path results = dir.resolve(EvalReports.RESULTS_FILE);
        // 模拟进程在第二题写入一半时中断：只保留第一行，再补半行。
        Files.writeString(results, Files.readAllLines(results).get(0) + "\n{\"runId\":\"run-1\",\"case",
                StandardCharsets.UTF_8);
        FakeExecutor resumed = new FakeExecutor();
        resumed.used.add("eval-run-1-case-b-r1");

        new EvaluationSession(loaded, settings("", 1, List.of()), resumed, new FakeJudge("COVERED"),
                (sourceId, content) -> 1, mapper, clock).run(dir);

        assertEquals(List.of("eval-run-1-case-b-r1-a2"), resumed.threads);
        List<RunRecord> records = EvalReports.readResults(dir, mapper);
        assertEquals(List.of("case-a#1", "case-b#1"), records.stream().map(RunRecord::key).toList());
    }

    @Test
    void refusesToMixAnotherCaseSetOrVariantIntoTheSameDirectory() {
        session(settings("run-1", 1, List.of()), new FakeJudge("COVERED")).run(dir);

        var otherSet = new EvaluationSession(loaded("fp-2"), settings("", 1, List.of()), executor,
                new FakeJudge("COVERED"), (sourceId, content) -> 1, mapper, clock);
        var otherVariant = new EvaluationSession(loaded, new EvaluationSession.Settings("", "pipeline-low", 1, List.of(),
                Duration.ofMinutes(1), false, Map.of()), executor, new FakeJudge("COVERED"), (s, c) -> 1, mapper, clock);

        assertTrue(assertThrows(IllegalStateException.class, () -> otherSet.run(dir)).getMessage().contains("题集指纹不同"));
        assertTrue(assertThrows(IllegalStateException.class, () -> otherVariant.run(dir)).getMessage().contains("变体"));
    }

    @Test
    void recordsTimeoutsAndExecutorExceptionsWithoutJudging() {
        executor.errors.put("问题A", "TIMEOUT: 超过 60 秒未完成，已登记停止");
        executor.failing.add("问题B");
        FakeJudge judge = new FakeJudge("COVERED");

        EvalSummary summary = session(settings("run-1", 1, List.of()), judge).run(dir);

        assertEquals(0, judge.calls);
        assertEquals(1, summary.overall().timeouts());
        assertEquals(1, summary.overall().harnessErrors());
        List<RunRecord> records = EvalReports.readResults(dir, mapper);
        assertEquals("TIMEOUT", records.get(0).score().primaryFailure());
        assertEquals("HARNESS_ERROR", records.get(1).score().primaryFailure());
        assertTrue(records.get(1).harnessError().contains("connection refused"));
    }

    @Test
    void rejudgeRescoresSavedAnswersWithoutRunningResearchAgain() {
        session(settings("run-1", 1, List.of()), new FakeJudge("MISSING")).run(dir);
        assertEquals(0, EvalSummary.of(EvalReports.readResults(dir, mapper)).overall().passed());
        int executed = executor.threads.size();

        EvalSummary summary = session(settings("run-1", 1, List.of()), new FakeJudge("COVERED")).rejudge(dir);

        assertEquals(executed, executor.threads.size());
        assertEquals(2, summary.overall().passed());
        assertEquals(2, EvalReports.readResults(dir, mapper).size());
    }

    @Test
    void repeatsSelectedCasesAndRejectsUnknownIds() {
        session(settings("run-1", 2, List.of("case-b")), new FakeJudge("COVERED")).run(dir);

        assertEquals(List.of("eval-run-1-case-b-r1", "eval-run-1-case-b-r2"), executor.threads);
        var unknown = session(settings("run-2", 1, List.of("case-z")), new FakeJudge("COVERED"));
        assertThrows(IllegalArgumentException.class, () -> unknown.run(dir.resolve("other")));
    }

    private EvaluationSession session(EvaluationSession.Settings settings, AnswerJudge judge) {
        return new EvaluationSession(loaded, settings, executor, judge, (sourceId, content) -> {
            indexed.add(sourceId);
            return 1;
        }, mapper, clock);
    }

    private EvaluationSession.Settings settings(String runId, int repeats, List<String> filter) {
        return new EvaluationSession.Settings(runId, "agent-low", repeats, filter, Duration.ofMinutes(1), true,
                Map.of("research.execution.task-mode", "agent"));
    }

    private EvalCases.Loaded loaded(String fingerprint) {
        var set = new EvalCaseSet(1, "2026-11-21", "", List.of(new EvalCaseSet.CorpusDoc("eval-doc", "doc.md")),
                List.of(caseA, caseB));
        return new EvalCases.Loaded(set, Map.of("eval-doc", "资料"), Map.of("cases.json", "h"), fingerprint);
    }

    private final class FakeExecutor implements EvaluationSession.CaseExecutor {
        final List<String> threads = new ArrayList<>();
        final Set<String> used = new HashSet<>();
        final Map<String, String> errors = new HashMap<>();
        final Set<String> failing = new HashSet<>();

        @Override
        public EvaluationSession.Execution execute(String question, String threadId, Duration timeout) {
            threads.add(threadId);
            used.add(threadId);
            if (failing.contains(question)) throw new IllegalStateException("connection refused");
            Map<String, Object> response = new HashMap<>();
            response.put("route", question.equals("问题A") ? "WEB" : "LOCAL_DATA");
            response.put("research_mode", "SIMPLE");
            response.put("execution_status", errors.containsKey(question) ? "STOPPED" : "SUCCESS");
            response.put("answer", "回答：" + question);
            response.put("turn_id", "turn-" + threadId);
            var events = List.of(
                    event(1, ConversationEventStore.EventType.LLM_CALL, Map.of("stage", "EntryNode", "attempt", 1)),
                    event(2, ConversationEventStore.EventType.LLM_RESULT, Map.of("outcome", "OK", "durationMillis", 900,
                            "promptTokens", 4000, "completionTokens", 30)),
                    event(3, ConversationEventStore.EventType.LLM_CALL, Map.of("stage", "FinalAnswerNode", "attempt", 1)),
                    event(4, ConversationEventStore.EventType.LLM_RESULT, Map.of("outcome", "OK", "durationMillis", 600,
                            "promptTokens", 100, "completionTokens", 40)));
            return new EvaluationSession.Execution(response, events, "turn-" + threadId, 1500, errors.get(question));
        }

        @Override
        public boolean threadUsed(String threadId) {
            return used.contains(threadId);
        }

        private ConversationEventStore.TurnEvent event(long id, ConversationEventStore.EventType type,
                Map<String, Object> payload) {
            return new ConversationEventStore.TurnEvent(id, type, "c" + id, mapper.valueToTree(payload),
                    OffsetDateTime.now());
        }
    }

    private static final class FakeJudge implements AnswerJudge {
        private final String factVerdict;
        int calls;

        FakeJudge(String factVerdict) {
            this.factVerdict = factVerdict;
        }

        @Override
        public JudgeVerdict judge(EvalCaseSet.EvalCase evalCase, RunOutcome outcome, String annotatedOn) {
            calls++;
            var facts = evalCase.requiredFacts().stream()
                    .map(fact -> new JudgeVerdict.FactVerdict(fact.id(), factVerdict, "")).toList();
            return new JudgeVerdict(facts, List.of(), List.of(), false, "", "", 1, 10, 5);
        }
    }
}
