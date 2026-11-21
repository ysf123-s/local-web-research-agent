package com.dataresearch.agent.evaluation;

import com.dataresearch.agent.context.ConversationEventStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 按冻结题集逐题执行研究、裁判打分并写报告。每题跑完立即追加结果，进程中断后用同一输出目录续跑，
 * 只补跑没有记录的题；续跑要求题集指纹、变体和运行编号与目录中的 run.json 一致。
 * 每题使用独立会话（eval-运行编号-题目-r次数），互不读取历史上下文。
 */
public final class EvaluationSession {

    private static final Logger log = LoggerFactory.getLogger(EvaluationSession.class);
    private static final DateTimeFormatter RUN_ID_TIME =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC);

    /** 执行一道题。error 非空表示未正常结束：以 TIMEOUT 开头为研究超时，其他为评测程序错误。 */
    public interface CaseExecutor {
        Execution execute(String question, String threadId, Duration timeout);

        /** 会话里已有消息时返回 true；续跑时换一个会话编号，不混入中断那次的残留事件。 */
        boolean threadUsed(String threadId);
    }

    public record Execution(Map<String, Object> response, List<ConversationEventStore.TurnEvent> events,
            String turnId, long durationMillis, String error) {
    }

    public interface CorpusIndexer {
        int index(String sourceId, String content);
    }

    /** runId 为空时，新运行按变体名加 UTC 时间生成编号，续跑沿用输出目录里的编号。 */
    public record Settings(String runId, String variant, int repeats, List<String> caseFilter, Duration caseTimeout,
            boolean ingestCorpus, Map<String, String> snapshot) {
        public Settings {
            if (repeats < 1) throw new IllegalArgumentException("repeats 必须大于 0");
            if (variant == null || !variant.matches("[A-Za-z0-9._-]+")) {
                throw new IllegalArgumentException("变体名只能包含字母、数字、点、下划线和连字符: " + variant);
            }
            runId = runId == null ? "" : runId;
            caseFilter = caseFilter == null ? List.of() : List.copyOf(caseFilter);
            snapshot = snapshot == null ? Map.of() : Map.copyOf(snapshot);
        }
    }

    private final EvalCases.Loaded cases;
    private final Settings settings;
    private final CaseExecutor executor;
    private final AnswerJudge judge;
    private final CorpusIndexer indexer;
    private final ObjectMapper mapper;
    private final Clock clock;

    public EvaluationSession(EvalCases.Loaded cases, Settings settings, CaseExecutor executor, AnswerJudge judge,
            CorpusIndexer indexer, ObjectMapper mapper, Clock clock) {
        this.cases = cases;
        this.settings = settings;
        this.executor = executor;
        this.judge = judge;
        this.indexer = indexer;
        this.mapper = mapper;
        this.clock = clock;
    }

    public EvalSummary run(Path dir) {
        RunRecord.RunInfo info = prepare(dir);
        List<EvalCaseSet.EvalCase> selected = selected(info.caseFilter());
        if (settings.ingestCorpus()) {
            cases.corpus().forEach((sourceId, content) ->
                    log.info("评测资料入库 {}：{} 个片段", sourceId, indexer.index(sourceId, content)));
        }
        if (EvalReports.dropIncompleteTail(dir)) log.warn("评测结果最后一行不完整（上次进程在写入时中断），已截掉");
        Set<String> done = EvalReports.readResults(dir, mapper).stream().map(RunRecord::key)
                .collect(Collectors.toSet());
        int total = selected.size() * info.repeats();
        int position = 0;
        for (EvalCaseSet.EvalCase evalCase : selected) {
            for (int repeat = 1; repeat <= info.repeats(); repeat++) {
                position++;
                if (done.contains(RunRecord.key(evalCase.id(), repeat))) continue;
                RunRecord record = runCase(info, evalCase, repeat);
                EvalReports.append(dir, record, mapper);
                log.info("评测 {}/{} {} 第 {} 次：{}，用时 {} 秒", position, total, evalCase.id(), repeat,
                        record.score().pass() ? "通过" : "未通过 " + record.score().failures(),
                        record.durationMillis() / 1000);
            }
        }
        return EvalReports.writeSummary(dir, info, cases.set(), EvalReports.readResults(dir, mapper), mapper);
    }

    /** 不重新执行研究，只用当前裁判重新判定已有回答，并重写结果与汇总。 */
    public EvalSummary rejudge(Path dir) {
        RunRecord.RunInfo info = EvalReports.readRunInfo(dir, mapper)
                .orElseThrow(() -> new IllegalStateException(dir + " 中没有 " + EvalReports.RUN_FILE));
        if (!info.fingerprint().equals(cases.fingerprint())) {
            throw new IllegalStateException("题集指纹与运行记录不一致，不能重判");
        }
        Map<String, EvalCaseSet.EvalCase> byId = cases.set().cases().stream()
                .collect(Collectors.toMap(EvalCaseSet.EvalCase::id, Function.identity()));
        List<RunRecord> updated = new ArrayList<>();
        for (RunRecord record : EvalReports.readResults(dir, mapper)) {
            EvalCaseSet.EvalCase evalCase = byId.get(record.caseId());
            if (evalCase == null) throw new IllegalStateException("题集中没有 " + record.caseId());
            JudgeVerdict verdict = judgeable(record.outcome(), record.harnessError())
                    ? judge.judge(evalCase, record.outcome(), cases.set().annotatedOn()) : null;
            updated.add(record.rejudged(verdict,
                    CaseScore.score(evalCase, record.outcome(), record.harnessError(), verdict)));
        }
        EvalReports.rewriteResults(dir, updated, mapper);
        return EvalReports.writeSummary(dir, info, cases.set(), updated, mapper);
    }

    private RunRecord runCase(RunRecord.RunInfo info, EvalCaseSet.EvalCase evalCase, int repeat) {
        String base = "eval-" + info.runId() + "-" + evalCase.id() + "-r" + repeat;
        String threadId = base;
        for (int attempt = 2; executor.threadUsed(threadId); attempt++) threadId = base + "-a" + attempt;
        Instant started = clock.instant();
        Execution execution;
        try {
            execution = executor.execute(evalCase.question(), threadId, settings.caseTimeout());
        }
        catch (RuntimeException exception) {
            execution = new Execution(null, List.of(), "", Duration.between(started, clock.instant()).toMillis(),
                    "EXCEPTION: " + exception);
        }
        RunOutcome outcome = execution.response() == null ? null : RunOutcome.from(execution.response(), mapper);
        JudgeVerdict verdict = null;
        if (judgeable(outcome, execution.error())) {
            try {
                verdict = judge.judge(evalCase, outcome, cases.set().annotatedOn());
            }
            catch (RuntimeException exception) {
                verdict = JudgeVerdict.failure("裁判异常: " + exception, 0, 0, 0);
            }
        }
        return new RunRecord(info.runId(), info.variant(), evalCase.id(), evalCase.category(), evalCase.tags(),
                repeat, threadId, execution.turnId(), started.toString(), execution.durationMillis(),
                execution.error(), outcome, TraceMetrics.from(execution.events()), verdict,
                CaseScore.score(evalCase, outcome, execution.error(), verdict));
    }

    private static boolean judgeable(RunOutcome outcome, String error) {
        return error == null && outcome != null && outcome.answered();
    }

    private RunRecord.RunInfo prepare(Path dir) {
        var existing = EvalReports.readRunInfo(dir, mapper);
        if (existing.isPresent()) {
            RunRecord.RunInfo info = existing.get();
            List<String> problems = new ArrayList<>();
            if (!info.fingerprint().equals(cases.fingerprint())) problems.add("题集指纹不同");
            if (!info.variant().equals(settings.variant())) problems.add("变体 " + info.variant() + " ≠ " + settings.variant());
            if (!settings.runId().isBlank() && !info.runId().equals(settings.runId())) {
                problems.add("运行编号 " + info.runId() + " ≠ " + settings.runId());
            }
            if (info.repeats() != settings.repeats()) problems.add("重复次数 " + info.repeats() + " ≠ " + settings.repeats());
            if (!info.caseFilter().equals(settings.caseFilter())) problems.add("题目范围不同");
            if (!problems.isEmpty()) {
                throw new IllegalStateException("输出目录 " + dir + " 已有另一次运行，不能续跑：" + String.join("；", problems));
            }
            log.info("续跑评测 {}（{}）", info.runId(), info.variant());
            return info;
        }
        selected(settings.caseFilter());
        String runId = settings.runId().isBlank()
                ? settings.variant() + "-" + RUN_ID_TIME.format(clock.instant()) : settings.runId();
        RunRecord.RunInfo info = new RunRecord.RunInfo(runId, settings.variant(), cases.set().version(),
                cases.set().annotatedOn(), cases.fingerprint(), clock.instant().toString(), settings.repeats(),
                settings.caseFilter(), settings.snapshot());
        EvalReports.writeRunInfo(dir, info, mapper);
        return info;
    }

    private List<EvalCaseSet.EvalCase> selected(List<String> filter) {
        if (filter.isEmpty()) return cases.set().cases();
        Set<String> known = cases.set().cases().stream().map(EvalCaseSet.EvalCase::id).collect(Collectors.toSet());
        List<String> unknown = filter.stream().filter(id -> !known.contains(id)).toList();
        if (!unknown.isEmpty()) throw new IllegalArgumentException("题集中没有这些题目: " + unknown);
        return cases.set().cases().stream().filter(evalCase -> filter.contains(evalCase.id())).toList();
    }
}
