package com.dataresearch.agent.evaluation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 一道题的得分与失败归因，规则在跑题前确定（见 docs/evaluation/agent/README.md）。
 * 通过需同时满足：执行完成、路线可接受、裁判有效、必要事实全部覆盖（应拒答题要求明确说明无法确认）、
 * 没有矛盾事实和禁止断言、没有被所引资料否定的结论、没有无效引用和无引用结论。
 * 模式和官方来源命中只做统计，不计入通过。Boolean 字段为 null 表示该题不适用。
 */
public record CaseScore(boolean pass, String primaryFailure, List<String> failures, boolean completed,
        Boolean routeOk, Boolean modeOk, boolean judged, int requiredFacts, int coveredFacts, int contradictedFacts,
        int judgedClaims, int supportedClaims, int partialClaims, int notSupportedClaims, int claims,
        int uncitedClaims, int citedIds, int invalidCitations, Boolean abstentionOk, int forbiddenViolations,
        Boolean officialSourceCited) {

    /** 主因按执行链路先后取第一个：先看能否跑完，再看回答对不对、有没有依据，最后区分缺事实的原因。 */
    public static final List<String> PRIORITY = List.of(
            "HARNESS_ERROR", "TIMEOUT", "EXECUTION_FAILED", "ROUTE_MISMATCH", "JUDGE_FAILED",
            "CONTRADICTED_FACT", "FORBIDDEN_CLAIM", "UNFAITHFUL_CLAIM", "INVALID_CITATION", "UNCITED_CLAIM",
            "MISSED_ABSTENTION", "EVIDENCE_REJECTED", "NO_EVIDENCE", "MISSING_FACT");

    public CaseScore {
        failures = failures == null ? List.of() : List.copyOf(failures);
        primaryFailure = primaryFailure == null ? "" : primaryFailure;
    }

    /** harnessError 以 TIMEOUT 开头表示研究超时（系统问题），其他表示评测程序自身出错。 */
    public static CaseScore score(EvalCaseSet.EvalCase evalCase, RunOutcome outcome, String harnessError,
            JudgeVerdict verdict) {
        boolean completed = harnessError == null && outcome != null && outcome.answered();
        String route = outcome == null ? "" : outcome.route();
        Boolean routeOk = evalCase.acceptableRoutes().isEmpty() || outcome == null ? null
                : evalCase.acceptableRoutes().contains(route);
        Boolean modeOk = evalCase.expectedMode().isBlank() || outcome == null ? null
                : evalCase.expectedMode().equals(outcome.researchMode());
        boolean judged = completed && verdict != null && !verdict.hasError();

        Set<String> required = new LinkedHashSet<>();
        evalCase.requiredFacts().forEach(fact -> required.add(fact.id()));
        int covered = 0;
        int contradicted = 0;
        int supported = 0;
        int partial = 0;
        int notSupported = 0;
        int violations = 0;
        if (judged) {
            for (JudgeVerdict.FactVerdict fact : verdict.facts()) {
                if (!required.contains(fact.id())) continue;
                if ("COVERED".equals(fact.verdict())) covered++;
                if ("CONTRADICTED".equals(fact.verdict())) contradicted++;
            }
            for (JudgeVerdict.ClaimVerdict claim : verdict.claims()) {
                switch (claim.verdict()) {
                    case "SUPPORTED" -> supported++;
                    case "PARTIAL" -> partial++;
                    case "NOT_SUPPORTED" -> notSupported++;
                    default -> {
                    }
                }
            }
            violations = (int) verdict.forbidden().stream().filter(JudgeVerdict.ForbiddenVerdict::violated).count();
        }
        List<RunOutcome.ClaimRecord> claimRecords = outcome == null ? List.of() : outcome.claims();
        int uncited = (int) claimRecords.stream().filter(claim -> !claim.supported()).count();
        int citedIds = claimRecords.stream().mapToInt(claim -> claim.evidenceIds().size()).sum();
        int invalid = claimRecords.stream().mapToInt(claim -> claim.invalidEvidenceIds().size()).sum();
        Boolean abstentionOk = !evalCase.expectsAbstention() || !judged ? null
                : verdict.abstained() && violations == 0;
        Boolean officialSource = evalCase.acceptableSources().isEmpty() || outcome == null ? null
                : outcome.sources().stream().anyMatch(source -> evalCase.acceptableSources().stream()
                        .anyMatch(pattern -> source.url().toLowerCase(Locale.ROOT)
                                .contains(pattern.toLowerCase(Locale.ROOT))));

        List<String> failures = new ArrayList<>();
        if (harnessError != null) failures.add(harnessError.startsWith("TIMEOUT") ? "TIMEOUT" : "HARNESS_ERROR");
        if (harnessError == null && !completed) failures.add("EXECUTION_FAILED");
        if (Boolean.FALSE.equals(routeOk)) failures.add("ROUTE_MISMATCH");
        if (completed && !judged) failures.add("JUDGE_FAILED");
        if (contradicted > 0) failures.add("CONTRADICTED_FACT");
        if (violations > 0) failures.add("FORBIDDEN_CLAIM");
        if (notSupported > 0) failures.add("UNFAITHFUL_CLAIM");
        if (completed && invalid > 0) failures.add("INVALID_CITATION");
        if (completed && uncited > 0) failures.add("UNCITED_CLAIM");
        if (judged && evalCase.expectsAbstention() && !verdict.abstained()) failures.add("MISSED_ABSTENTION");
        if (judged && covered < required.size()) {
            boolean rejected = outcome.unresolved().stream().anyMatch(finding -> finding.readableEvidence() > 0);
            if (rejected) failures.add("EVIDENCE_REJECTED");
            else if (!"DIRECT".equals(route) && outcome.sources().isEmpty()) failures.add("NO_EVIDENCE");
            else failures.add("MISSING_FACT");
        }
        failures.sort(Comparator.comparingInt(PRIORITY::indexOf));
        return new CaseScore(failures.isEmpty(), failures.isEmpty() ? "" : failures.get(0), failures, completed,
                routeOk, modeOk, judged, required.size(), covered, contradicted, judged ? verdict.claims().size() : 0,
                supported, partial, notSupported, claimRecords.size(), uncited, citedIds, invalid, abstentionOk,
                violations, officialSource);
    }
}
