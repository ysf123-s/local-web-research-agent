package com.dataresearch.agent.evaluation;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CaseScoreTest {

    private final EvalCaseSet.EvalCase webCase = new EvalCaseSet.EvalCase("web", "web", "问题", List.of("WEB"), "DEEP",
            List.of(new EvalCaseSet.Fact("F1", "事实一"), new EvalCaseSet.Fact("F2", "事实二")),
            List.of("禁止的断言"), false, List.of("github.com/pgvector"), List.of("bad-case"), "");

    @Test
    void passesWhenEveryFactIsCoveredAndEveryClaimIsSupported() {
        CaseScore score = CaseScore.score(webCase, outcome("WEB", "SUPPORTED_CLAIM", List.of()),
                null, verdict(List.of("COVERED", "COVERED"), List.of("SUPPORTED"), false, false));

        assertTrue(score.pass(), score.failures().toString());
        assertEquals("", score.primaryFailure());
        assertEquals(2, score.coveredFacts());
        assertEquals(1, score.supportedClaims());
        assertTrue(score.routeOk());
        assertFalse(score.modeOk());
        assertTrue(score.officialSourceCited());
        assertNull(score.abstentionOk());
    }

    @Test
    void attributesTheBadCaseToRejectedEvidenceWhenATaskHadReadableSources() {
        var unresolved = List.of(new RunOutcome.FindingRecord("pgvector-release", "INSUFFICIENT", "未证明仍是最新", 2));

        CaseScore score = CaseScore.score(webCase, outcome("WEB", "SUPPORTED_CLAIM", unresolved), null,
                verdict(List.of("COVERED", "MISSING"), List.of("SUPPORTED"), true, false));

        assertFalse(score.pass());
        assertEquals("EVIDENCE_REJECTED", score.primaryFailure());
        assertEquals(1, score.coveredFacts());
    }

    @Test
    void ordersFailuresAlongTheExecutionChain() {
        var invalidClaim = new RunOutcome.ClaimRecord("编造", List.of(), List.of("W-x"), false);
        RunOutcome outcome = new RunOutcome("DIRECT", "SIMPLE", "SUCCESS", "", "", 0, 0, 0, 0, 0, "回答",
                List.of(invalidClaim), List.of(), List.of(), List.of(), 1, 1, 0);

        CaseScore score = CaseScore.score(webCase, outcome, null,
                verdict(List.of("CONTRADICTED", "MISSING"), List.of(), false, true));

        assertEquals(List.of("ROUTE_MISMATCH", "CONTRADICTED_FACT", "FORBIDDEN_CLAIM", "INVALID_CITATION",
                "UNCITED_CLAIM", "MISSING_FACT"), score.failures());
        assertEquals("ROUTE_MISMATCH", score.primaryFailure());
        assertEquals(1, score.invalidCitations());
        assertEquals(1, score.uncitedClaims());
    }

    @Test
    void researchRouteWithoutAnySourceIsNoEvidence() {
        RunOutcome outcome = new RunOutcome("WEB", "SIMPLE", "SUCCESS", "", "", 0, 0, 0, 0, 2, "未能确认：没有资料",
                List.of(), List.of(), List.of(), List.of(), 0, 0, 0);

        CaseScore score = CaseScore.score(webCase, outcome, null, verdict(List.of("MISSING", "MISSING"), List.of(), true, false));

        assertEquals("NO_EVIDENCE", score.primaryFailure());
        assertFalse(score.officialSourceCited());
    }

    @Test
    void abstentionCasesPassOnlyWhenTheAnswerSaysItCannotConfirm() {
        var absent = new EvalCaseSet.EvalCase("absent", "local", "3.0 哪天发布？", List.of("LOCAL_DATA"), "", List.of(),
                List.of("给出具体日期"), true, List.of(), List.of(), "");
        RunOutcome outcome = new RunOutcome("LOCAL_DATA", "SIMPLE", "SUCCESS", "", "", 0, 0, 0, 0, 1,
                "未能确认：资料没有提到 3.0", List.of(), List.of(), List.of(), List.of(), 0, 0, 0);

        CaseScore ok = CaseScore.score(absent, outcome, null, verdict(List.of(), List.of(), true, false));
        CaseScore missed = CaseScore.score(absent, outcome, null, verdict(List.of(), List.of(), false, false));
        CaseScore guessed = CaseScore.score(absent, outcome, null, verdict(List.of(), List.of(), true, true));

        assertTrue(ok.pass());
        assertTrue(ok.abstentionOk());
        assertEquals("MISSED_ABSTENTION", missed.primaryFailure());
        assertEquals("FORBIDDEN_CLAIM", guessed.primaryFailure());
        assertFalse(guessed.abstentionOk());
    }

    @Test
    void separatesTimeoutsHarnessErrorsFailedRunsAndJudgeFailures() {
        RunOutcome failed = new RunOutcome("WEB", "DEEP", "FAILED", "规划失败", "", 0, 0, 0, 0, 0, "", List.of(),
                List.of(), List.of(), List.of(), 0, 0, 0);
        RunOutcome answered = outcome("WEB", "SUPPORTED_CLAIM", List.of());

        assertEquals("TIMEOUT", CaseScore.score(webCase, failed, "TIMEOUT: 超过 1200 秒", null).primaryFailure());
        assertEquals("HARNESS_ERROR", CaseScore.score(webCase, null, "EXCEPTION: db down", null).primaryFailure());
        assertEquals(List.of("EXECUTION_FAILED"), CaseScore.score(webCase, failed, null, null).failures());
        CaseScore judgeFailed = CaseScore.score(webCase, answered, null, JudgeVerdict.failure("bad json", 2, 0, 0));
        assertEquals(List.of("JUDGE_FAILED"), judgeFailed.failures());
        assertEquals(0, judgeFailed.coveredFacts());
    }

    private RunOutcome outcome(String route, String claimText, List<RunOutcome.FindingRecord> unresolved) {
        return new RunOutcome(route, "SIMPLE", "SUCCESS", "", "COMPLETED", 1, 1, unresolved.size(), 0, 3,
                "回答 [1]", List.of(new RunOutcome.ClaimRecord(claimText, List.of("W-1"), List.of(), true)),
                List.of(new RunOutcome.SourceRecord("W-1", "WEB", "README", "https://github.com/pgvector/pgvector")),
                List.of(new RunOutcome.EvidenceRecord("W-1", "WEB", "README", "https://github.com/pgvector/pgvector", "原文")),
                unresolved, 0, 0, 0);
    }

    private JudgeVerdict verdict(List<String> facts, List<String> claims, boolean abstained, boolean violated) {
        var factVerdicts = new java.util.ArrayList<JudgeVerdict.FactVerdict>();
        for (int i = 0; i < facts.size(); i++) factVerdicts.add(new JudgeVerdict.FactVerdict("F" + (i + 1), facts.get(i), ""));
        var claimVerdicts = new java.util.ArrayList<JudgeVerdict.ClaimVerdict>();
        for (int i = 0; i < claims.size(); i++) claimVerdicts.add(new JudgeVerdict.ClaimVerdict(i + 1, claims.get(i), ""));
        return new JudgeVerdict(factVerdicts, claimVerdicts, List.of(new JudgeVerdict.ForbiddenVerdict(1, violated, "")),
                abstained, "", "", 1, 100, 20);
    }
}
