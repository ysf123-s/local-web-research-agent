package com.dataresearch.agent.evaluation;

import java.util.List;

/**
 * 冻结的端到端评测题集。每道题写明可接受的路线、能用"是/否"判断的必要事实、不允许断言的内容，
 * 以及资料里没有答案、应当说明无法确认的题；LOCAL_DATA 与 BOTH 题依赖随题集冻结的虚构本地资料。
 */
public record EvalCaseSet(int version, String annotatedOn, String description,
        List<CorpusDoc> corpus, List<EvalCase> cases) {

    public EvalCaseSet {
        annotatedOn = annotatedOn == null ? "" : annotatedOn;
        description = description == null ? "" : description;
        corpus = corpus == null ? List.of() : List.copyOf(corpus);
        cases = cases == null ? List.of() : List.copyOf(cases);
    }

    /** 评测开始前写入向量库的本地资料；sourceId 固定，重复写入覆盖同一批片段。 */
    public record CorpusDoc(String sourceId, String file) {
    }

    /**
     * acceptableRoutes 为空表示不检查路线。expectedMode 为空表示 SIMPLE、DEEP 均可；模式只记录，不计入通过。
     * acceptableSources 是官方来源的网址片段，只用于统计官方来源命中，不计入通过。
     */
    public record EvalCase(String id, String category, String question, List<String> acceptableRoutes,
            String expectedMode, List<Fact> requiredFacts, List<String> forbiddenClaims,
            boolean expectsAbstention, List<String> acceptableSources, List<String> tags, String notes) {

        public EvalCase {
            category = category == null ? "" : category;
            question = question == null ? "" : question;
            acceptableRoutes = acceptableRoutes == null ? List.of() : List.copyOf(acceptableRoutes);
            expectedMode = expectedMode == null ? "" : expectedMode;
            requiredFacts = requiredFacts == null ? List.of() : List.copyOf(requiredFacts);
            forbiddenClaims = forbiddenClaims == null ? List.of() : List.copyOf(forbiddenClaims);
            acceptableSources = acceptableSources == null ? List.of() : List.copyOf(acceptableSources);
            tags = tags == null ? List.of() : List.copyOf(tags);
            notes = notes == null ? "" : notes;
        }
    }

    public record Fact(String id, String statement) {
    }
}
