package com.dataresearch.agent.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ClaimTextCheckTest {

    private static final String ZH_EVIDENCE =
            "Spring AI Alibaba Graph 是面向 Java 开发者的工作流和多智能体框架，2024 年开源。";
    private static final String EN_EVIDENCE =
            "Spring AI Alibaba Graph is a workflow and multi-agent framework for Java developers.";

    @Test
    void claimRestatingTheEvidenceMatches() {
        assertEquals(ClaimTextCheck.MATCHED, ClaimTextCheck.check("Graph 是一个多智能体框架", ZH_EVIDENCE));
        assertEquals(ClaimTextCheck.MATCHED,
                ClaimTextCheck.check("Spring AI Alibaba Graph is a multi-agent framework", EN_EVIDENCE));
    }

    @Test
    void claimAboutSomethingElseIsUnmatched() {
        assertEquals(ClaimTextCheck.UNMATCHED, ClaimTextCheck.check("该项目由腾讯维护并收费使用", ZH_EVIDENCE));
        assertEquals(ClaimTextCheck.UNMATCHED,
                ClaimTextCheck.check("PostgreSQL supports logical replication slots", EN_EVIDENCE));
    }

    @Test
    void englishNamesInAChineseClaimAreComparedAgainstEnglishPages() {
        // 中文结论、英文原文：中文词无法比较被跳过,但产品名仍能对上。
        assertEquals(ClaimTextCheck.MATCHED, ClaimTextCheck.check("Spring AI Alibaba Graph 支持多智能体", EN_EVIDENCE));
    }

    @Test
    void nothingComparableIsNotChecked() {
        // 纯中文结论对英文原文：没有可比较的词,不能判定,也不误杀。
        assertEquals(ClaimTextCheck.NOT_CHECKED, ClaimTextCheck.check("它支持多智能体协作", EN_EVIDENCE));
        assertEquals(ClaimTextCheck.NOT_CHECKED, ClaimTextCheck.check("任意结论", ""));
        assertEquals(ClaimTextCheck.NOT_CHECKED, ClaimTextCheck.check("a b", EN_EVIDENCE));
    }

    @Test
    void numbersMustAppearToCount() {
        assertEquals(ClaimTextCheck.MATCHED, ClaimTextCheck.check("2024 开源", ZH_EVIDENCE));
        assertEquals(ClaimTextCheck.UNMATCHED, ClaimTextCheck.check("1999 2001 2018", ZH_EVIDENCE));
    }
}
