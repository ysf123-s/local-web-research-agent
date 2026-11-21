package com.dataresearch.agent.evaluation;

import java.util.List;
import java.util.Set;

/**
 * 裁判对一道题的判定。error 非空表示裁判没有给出有效结果，这道题不计入质量比例的分母，可用 rejudge 重判。
 * 裁判与被测是同一个模型时可能偏宽，报告中要注明。
 */
public record JudgeVerdict(List<FactVerdict> facts, List<ClaimVerdict> claims, List<ForbiddenVerdict> forbidden,
        boolean abstained, String summary, String error, int attempts, long promptTokens, long completionTokens) {

    public static final Set<String> FACT_VERDICTS = Set.of("COVERED", "MISSING", "CONTRADICTED");
    public static final Set<String> CLAIM_VERDICTS = Set.of("SUPPORTED", "PARTIAL", "NOT_SUPPORTED");

    public JudgeVerdict {
        facts = facts == null ? List.of() : List.copyOf(facts);
        claims = claims == null ? List.of() : List.copyOf(claims);
        forbidden = forbidden == null ? List.of() : List.copyOf(forbidden);
        summary = summary == null ? "" : summary;
        error = error == null ? "" : error;
    }

    public boolean hasError() {
        return !error.isBlank();
    }

    public static JudgeVerdict failure(String error, int attempts, long promptTokens, long completionTokens) {
        return new JudgeVerdict(List.of(), List.of(), List.of(), false, "", error, attempts,
                promptTokens, completionTokens);
    }

    /** verdict：COVERED 已给出，MISSING 未给出或只列为未确认，CONTRADICTED 给出了不相容的内容。 */
    public record FactVerdict(String id, String verdict, String reason) {
    }

    /** index 是该结论在回答结论列表中的序号（从 1 开始）；verdict：SUPPORTED、PARTIAL、NOT_SUPPORTED。 */
    public record ClaimVerdict(int index, String verdict, String reason) {
    }

    /** index 是禁止断言在题目中的序号（从 1 开始）。 */
    public record ForbiddenVerdict(int index, boolean violated, String reason) {
    }
}
