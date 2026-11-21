package com.dataresearch.agent.evaluation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * 汇总一次运行的逐题结果。分母约定：事实覆盖包括执行失败的题（记 0 覆盖），只排除裁判失败的题；
 * 忠实度只算裁判判过的带引用结论；耗时分位数按最近秩计算。
 */
public record EvalSummary(Metrics overall, Map<String, Metrics> byCategory, Map<String, Metrics> byTag,
        Map<String, Integer> primaryFailures, List<FailedRun> failed) {

    public record FailedRun(String caseId, int repeat, String primaryFailure, List<String> failures,
            String judgeSummary) {
    }

    public record Metrics(int runs, int passed, int completed, int harnessErrors, int timeouts, int judgeFailures,
            int routeChecked, int routeOk, int requiredFacts, int coveredFacts, int contradictedFacts,
            int judgedClaims, int supportedClaims, int partialClaims, int notSupportedClaims, int claims,
            int uncitedClaims, int citedIds, int invalidCitations, int abstentionCases, int abstentionOk,
            int forbiddenViolations, int sourceChecked, int sourceOk, long toolCalls, long llmCalls,
            int llmFailures, int llmRetries, int skillReads, long promptTokens, long completionTokens,
            long judgePromptTokens, long judgeCompletionTokens, long medianMillis, long p90Millis, long maxMillis) {

        public static Metrics of(List<RunRecord> records) {
            int passed = 0, completed = 0, harness = 0, timeouts = 0, judgeFailures = 0, routeChecked = 0;
            int routeOk = 0, required = 0, covered = 0, contradicted = 0, judgedClaims = 0, supported = 0;
            int partial = 0, notSupported = 0, claims = 0, uncited = 0, citedIds = 0, invalid = 0;
            int abstentionCases = 0, abstentionOk = 0, violations = 0, sourceChecked = 0, sourceOk = 0;
            int llmFailures = 0, llmRetries = 0, skillReads = 0;
            long toolCalls = 0, llmCalls = 0, promptTokens = 0, completionTokens = 0, judgePrompt = 0;
            long judgeCompletion = 0;
            List<Long> durations = new ArrayList<>();
            for (RunRecord record : records) {
                CaseScore score = record.score();
                if (score.pass()) passed++;
                if (score.completed()) completed++;
                if (score.failures().contains("HARNESS_ERROR")) harness++;
                if (score.failures().contains("TIMEOUT")) timeouts++;
                boolean judgeFailed = score.failures().contains("JUDGE_FAILED");
                if (judgeFailed) judgeFailures++;
                if (score.routeOk() != null) {
                    routeChecked++;
                    if (score.routeOk()) routeOk++;
                }
                if (!judgeFailed) {
                    required += score.requiredFacts();
                    covered += score.coveredFacts();
                    contradicted += score.contradictedFacts();
                }
                judgedClaims += score.judgedClaims();
                supported += score.supportedClaims();
                partial += score.partialClaims();
                notSupported += score.notSupportedClaims();
                claims += score.claims();
                uncited += score.uncitedClaims();
                citedIds += score.citedIds();
                invalid += score.invalidCitations();
                if (score.abstentionOk() != null) {
                    abstentionCases++;
                    if (score.abstentionOk()) abstentionOk++;
                }
                violations += score.forbiddenViolations();
                if (score.officialSourceCited() != null) {
                    sourceChecked++;
                    if (score.officialSourceCited()) sourceOk++;
                }
                TraceMetrics trace = record.trace();
                toolCalls += trace.toolCalls();
                llmCalls += trace.llmCalls();
                llmFailures += trace.llmFailures();
                llmRetries += trace.llmRetries();
                skillReads += trace.skillsRead().size();
                promptTokens += trace.promptTokens();
                completionTokens += trace.completionTokens();
                if (record.judge() != null) {
                    judgePrompt += record.judge().promptTokens();
                    judgeCompletion += record.judge().completionTokens();
                }
                durations.add(record.durationMillis());
            }
            durations.sort(Long::compare);
            return new Metrics(records.size(), passed, completed, harness, timeouts, judgeFailures, routeChecked,
                    routeOk, required, covered, contradicted, judgedClaims, supported, partial, notSupported, claims,
                    uncited, citedIds, invalid, abstentionCases, abstentionOk, violations, sourceChecked, sourceOk,
                    toolCalls, llmCalls, llmFailures, llmRetries, skillReads, promptTokens, completionTokens,
                    judgePrompt, judgeCompletion, percentile(durations, 50), percentile(durations, 90),
                    durations.isEmpty() ? 0 : durations.get(durations.size() - 1));
        }

        /** 最近秩：第 ceil(p/100 × n) 个值。 */
        static long percentile(List<Long> sorted, int percent) {
            if (sorted.isEmpty()) return 0;
            int rank = (int) Math.ceil(percent / 100.0 * sorted.size());
            return sorted.get(Math.max(0, Math.min(sorted.size(), rank) - 1));
        }
    }

    public static EvalSummary of(List<RunRecord> records) {
        Map<String, Metrics> byCategory = new TreeMap<>();
        Map<String, Metrics> byTag = new TreeMap<>();
        records.stream().map(RunRecord::category).distinct()
                .forEach(category -> byCategory.put(category, Metrics.of(filter(records, r -> category.equals(r.category())))));
        records.stream().flatMap(record -> record.tags().stream()).distinct()
                .forEach(tag -> byTag.put(tag, Metrics.of(filter(records, r -> r.tags().contains(tag)))));
        Map<String, Integer> primary = new LinkedHashMap<>();
        for (String failure : CaseScore.PRIORITY) {
            int count = (int) records.stream().filter(r -> failure.equals(r.score().primaryFailure())).count();
            if (count > 0) primary.put(failure, count);
        }
        List<FailedRun> failed = records.stream().filter(record -> !record.score().pass())
                .map(record -> new FailedRun(record.caseId(), record.repeat(), record.score().primaryFailure(),
                        record.score().failures(), record.judge() == null ? "" : record.judge().summary()))
                .toList();
        return new EvalSummary(Metrics.of(records), byCategory, byTag, primary, failed);
    }

    private static List<RunRecord> filter(List<RunRecord> records, Predicate<RunRecord> predicate) {
        return records.stream().filter(predicate).toList();
    }
}
