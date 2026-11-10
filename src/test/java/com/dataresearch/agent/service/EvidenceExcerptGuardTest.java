package com.dataresearch.agent.service;

import com.dataresearch.agent.context.ModelInputBudget;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.prompt.PromptTemplate;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 固定长资料验证预算选段；这里只检查模型实际收到的原文，不代表模型语义判断。 */
class EvidenceExcerptGuardTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final ModelInputBudget budget = ModelInputBudget.standalone();
    private final PromptTemplate template = new PromptTemplate("""
            Question: {question}
            Local: {localEvidence}
            Web: {webEvidence}
            Findings: {researchFindings}
            Unresolved: {unresolvedFindings}
            Answer: {webAnswer}
            """);

    @Test
    void retainsDistantScopeAndNegationWithoutMatchingQuestionWords() {
        String fact = "NovaCache supports shared-cache operation for reusing cached results.";
        String scope = "This feature is limited to one process. Cross-process sharing is not supported.";
        assertWebExcerpt("Does NovaCache support shared-cache operation?", fact, scope);
    }

    @Test
    void retainsChineseLimitsAndNegationFarFromTheCapability() {
        assertWebExcerpt("星河缓存支持共享缓存吗？", "星河缓存支持共享缓存。",
                "此功能仅限单进程使用。跨进程共享不支持。");
    }

    @Test
    void doesNotCutAConditionAtTheOldCharacterWindowBoundary() {
        assertWebExcerpt("What does NovaCache support?",
                "Background. ".repeat(24) + "NovaCache supports shared caching, but only within one process; "
                        + "cross-process sharing is not supported.", "");
    }

    @Test
    void retainsAnEnglishExceptionWithoutANegation() {
        assertWebExcerpt("Does NovaCache support shared caching?", "NovaCache supports shared caching.",
                "This feature requires an enterprise license.");
    }

    @Test
    void retainsTimeAndUpperBoundRatherThanJustTheNumber() {
        assertWebExcerpt("What is NovaCache's request budget?", "NovaCache's request budget is 100 credits.",
                "As of 2026-10-08, this is an upper limit, not actual usage.");
    }

    @Test
    void localParentEvidenceKeepsItsDistantCondition() {
        String fact = "星河缓存支持共享缓存。";
        String scope = "此功能仅限单进程使用。跨进程共享不支持。";
        String parent = body(fact, scope);
        var hit = new HybridRetrievalService.RetrievalHit("L-scope", fact, "P-scope", "缓存手册", parent,
                Map.of("source", "manual"), 1, List.of("KEYWORD"));
        var view = new EvidenceInput(mapper, budget, "星河缓存支持共享缓存吗？", List.of(hit), List.of(),
                List.of(), List.of(), true);
        String input = fit(view, "星河缓存支持共享缓存吗？", 450);
        assertTrue(input.contains(fact), input);
        assertTrue(input.contains(scope), input);
        assertTrue(view.hasReadableEvidence("LOCAL_DATA"));
        assertEquals(parent, hit.parentText());
    }

    @Test
    void constraintsThatCannotFitMustNotLeaveAnUnqualifiedCapability() {
        String fact = "NovaCache supports shared caching.";
        String scope = "This feature is limited to " + "one named deployment environment ".repeat(120)
                + "; cross-process sharing is not supported.";
        var source = source(body(fact, scope));
        var view = webInput("Does NovaCache support shared caching?", source);
        String input = fit(view, "Does NovaCache support shared caching?", 450);
        assertFalse(input.contains(fact), "不能只保留能力句而丢失装不下的限制句：" + input);
        assertFalse(view.hasReadableEvidence("WEB"), "省略说明不算可读证据");
        assertTrue(input.contains(source.url()), "保留身份信息，仍可按原有流程补读");
        assertTrue(input.contains("省略"));
    }

    @Test
    void wideBudgetKeepsTheExactOriginalText() {
        String original = body("NovaCache supports shared caching.", "This feature is limited to one process.");
        var source = source(original);
        String input = fit(webInput("NovaCache shared caching", source), "NovaCache shared caching", 10000);
        assertTrue(input.contains(mapper.valueToTree(original).toString()));
        assertFalse(input.contains("原文已节选"));
    }

    @Test
    void tracksWithheldBodyEvenWhenItsIdentityIsLaterRemovedAndClearsItWhenBudgetGrows() {
        String fact = "NovaCache supports shared caching.";
        String scope = "This feature is limited to " + "one named deployment environment ".repeat(120) + ".";
        var source = new AiSearchService.WebSource("Fictional manual", "https://example.org/" + "identity-path-".repeat(500),
                body(fact, scope), "2026-10-08");
        var view = webInput("NovaCache shared caching", source);
        fit(view, "NovaCache shared caching", 450);
        assertFalse(view.visibleIds().contains(source.evidenceId()));
        assertTrue(view.withheldIds().contains(source.evidenceId()));
        assertTrue(view.readableIds().isEmpty());
        // WorkingContext 释放历史空间后可能重新整理输入，不能沿用上一次的小预算状态。
        fit(view, "NovaCache shared caching", 20000);
        assertTrue(view.readableIds().contains(source.evidenceId()));
        assertTrue(view.withheldIds().isEmpty());
    }

    private void assertWebExcerpt(String question, String fact, String scope) {
        var source = source(body(fact, scope));
        var view = webInput(question, source);
        String input = fit(view, question, 450);
        // 不要求保留无关背景；能力和限制本身必须完整存在，不由测试生成新摘要。
        String relevantFact = fact.startsWith("Background.") ? fact.substring(fact.indexOf("NovaCache")) : fact;
        assertTrue(input.contains(relevantFact), input);
        if (!scope.isBlank()) assertTrue(input.contains(scope), input);
        assertTrue(view.hasReadableEvidence("WEB"));
        assertEquals(body(fact, scope), source.evidenceText());
        assertTrue(input.contains(source.evidenceId()));
    }

    private String fit(EvidenceInput view, String question, int allowance) {
        String input = view.fit(template, Map.of("question", question, "webAnswer", ""), allowance);
        assertTrue(budget.userTokens(input) <= allowance);
        return input;
    }

    private EvidenceInput webInput(String question, AiSearchService.WebSource source) {
        return new EvidenceInput(mapper, budget, question, List.of(), List.of(source), List.of(), List.of(), true);
    }

    private AiSearchService.WebSource source(String content) {
        return new AiSearchService.WebSource("Fictional manual", "https://example.org/novacache", content, "2026-10-08");
    }

    private String body(String fact, String scope) {
        return fact + "\n" + "Installation and architecture background information. ".repeat(300) + "\n" + scope;
    }
}
