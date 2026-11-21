package com.dataresearch.agent.evaluation;

import java.util.List;
import java.util.Map;

/**
 * results.jsonl 中的一行：一道题跑一次的完整记录。保存回答、引用资料与调用统计，
 * 裁判规则调整后可以用 rejudge 重判，不必重新跑研究。
 */
public record RunRecord(String runId, String variant, String caseId, String category, List<String> tags,
        int repeat, String threadId, String turnId, String startedAt, long durationMillis, String harnessError,
        RunOutcome outcome, TraceMetrics trace, JudgeVerdict judge, CaseScore score) {

    public RunRecord {
        tags = tags == null ? List.of() : List.copyOf(tags);
        trace = trace == null ? TraceMetrics.EMPTY : trace;
    }

    public String key() {
        return key(caseId, repeat);
    }

    public static String key(String caseId, int repeat) {
        return caseId + "#" + repeat;
    }

    public RunRecord rejudged(JudgeVerdict judge, CaseScore score) {
        return new RunRecord(runId, variant, caseId, category, tags, repeat, threadId, turnId, startedAt,
                durationMillis, harnessError, outcome, trace, judge, score);
    }

    /**
     * run.json：一次运行的身份与配置快照。续跑时题集指纹、变体和运行编号必须一致，
     * 防止把不同题集或不同配置的结果混进同一个目录。
     */
    public record RunInfo(String runId, String variant, int caseSetVersion, String annotatedOn, String fingerprint,
            String startedAt, int repeats, List<String> caseFilter, Map<String, String> settings) {
        public RunInfo {
            caseFilter = caseFilter == null ? List.of() : List.copyOf(caseFilter);
            settings = settings == null ? Map.of() : Map.copyOf(settings);
        }
    }
}
