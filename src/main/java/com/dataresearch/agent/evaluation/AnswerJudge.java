package com.dataresearch.agent.evaluation;

/** 给一道题的回答打分；实现不得抛出异常，失败时返回带 error 的判定。 */
public interface AnswerJudge {

    JudgeVerdict judge(EvalCaseSet.EvalCase evalCase, RunOutcome outcome, String annotatedOn);
}
