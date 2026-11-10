package com.dataresearch.agent.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AnswerCitationsTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private final AiSearchService.WebSource verified = AiSearchService.WebSource.verified(
            "Spring AI Alibaba", "https://github.com/alibaba/spring-ai-alibaba", "snippet", "",
            "Spring AI Alibaba is an agentic AI framework for Java developers.", "jsoup");
    private final AiSearchService.WebSource candidateOnly = new AiSearchService.WebSource(
            "Unchecked", "https://example.org/unchecked", "unverified claim", "");
    private final HybridRetrievalService.RetrievalHit localHit = new HybridRetrievalService.RetrievalHit(
            "design.md:parent:0:child:1", "本项目使用 PostgreSQL", "design.md:parent:0", "架构设计",
            "本项目使用 PostgreSQL 存储事件", Map.of("sourceId", "design.md"), 0.8, List.of("dense"));

    @Test
    void numbersValidCitationsAndListsOnlyCitedSources() {
        var available = AnswerCitations.citableSources(List.of(verified, candidateOnly), List.of(localHit), mapper);

        var result = AnswerCitations.assemble(List.of(
                new AnswerCitations.Claim("它是面向 Java 的 Agent 框架", List.of(verified.evidenceId())),
                new AnswerCitations.Claim("项目用 PostgreSQL 存事件", List.of("design.md:parent:0:child:1")),
                new AnswerCitations.Claim("Java 项目使用 PostgreSQL",
                        List.of(verified.evidenceId(), "design.md:parent:0:child:1"))),
                "", available);

        assertEquals("""
                它是面向 Java 的 Agent 框架 [1]
                项目用 PostgreSQL 存事件 [2]
                Java 项目使用 PostgreSQL [1][2]

                来源：
                [1] Spring AI Alibaba — https://github.com/alibaba/spring-ai-alibaba（%s）
                [2] 本地资料：架构设计（design.md:parent:0:child:1）""".formatted(verified.evidenceId()),
                result.answer());
        assertEquals(0, result.unsupportedClaims());
        assertEquals(0, result.invalidCitations());
        assertEquals(2, result.sources().size());
    }

    @Test
    void marksClaimsWithoutValidEvidenceAndDropsUnknownIds() {
        var available = AnswerCitations.citableSources(List.of(verified, candidateOnly), List.of(), mapper);

        var result = AnswerCitations.assemble(List.of(
                new AnswerCitations.Claim("GitHub 星数超过 10 万", List.of()),
                new AnswerCitations.Claim("官方推荐搭配 Qwen", List.of("W-ffffffffffffffff")),
                new AnswerCitations.Claim("来自未核查摘要", List.of(candidateOnly.url())),
                new AnswerCitations.Claim("它是 Java 框架", List.of(" " + verified.evidenceId().toUpperCase() + " ",
                        "W-0000000000000000"))),
                "官方是否支持 Go 无法确认。", available);

        assertEquals(3, result.unsupportedClaims());
        assertEquals(3, result.invalidCitations());
        assertTrue(result.answer().contains("GitHub 星数超过 10 万 " + AnswerCitations.UNSUPPORTED_MARK));
        assertTrue(result.answer().contains("官方推荐搭配 Qwen " + AnswerCitations.UNSUPPORTED_MARK));
        assertTrue(result.answer().contains("来自未核查摘要 " + AnswerCitations.UNSUPPORTED_MARK));
        assertTrue(result.answer().contains("它是 Java 框架 [1]"));
        assertTrue(result.answer().contains("未能确认：官方是否支持 Go 无法确认。"));
        assertFalse(result.answer().contains("https://example.org/unchecked"));

        var last = result.claims().get(3);
        assertTrue(last.supported());
        assertEquals(List.of(verified.evidenceId()), last.evidenceIds());
        assertEquals(List.of("W-0000000000000000"), last.invalidEvidenceIds());
    }

    @Test
    void lowOverlapIsDiagnosticAndDoesNotRemoveExistingCitations() {
        var available = AnswerCitations.citableSources(List.of(verified), List.of(localHit), mapper);

        var result = AnswerCitations.assemble(List.of(
                // 编号真实存在,但原文讲的是 Java Agent 框架,与 PostgreSQL 无关。
                new AnswerCitations.Claim("PostgreSQL supports logical replication",
                        List.of(verified.evidenceId())),
                // 代码只记录词面差异；内容是否相关仍由回答模型核对。
                new AnswerCitations.Claim("项目使用 PostgreSQL 存储事件",
                        List.of("design.md:parent:0:child:1", verified.evidenceId()))),
                "", available);

        assertEquals(0, result.unsupportedClaims());
        assertEquals(0, result.invalidCitations());
        assertEquals(2, result.mismatchedCitations());
        var first = result.claims().get(0);
        assertTrue(first.supported());
        assertEquals(List.of(verified.evidenceId()), first.evidenceIds());
        assertEquals(ClaimTextCheck.UNMATCHED, first.textCheck());
        assertEquals(List.of(verified.evidenceId()), first.mismatchedEvidenceIds());
        var second = result.claims().get(1);
        assertTrue(second.supported());
        assertEquals(ClaimTextCheck.MATCHED, second.textCheck());
        assertEquals(List.of("design.md:parent:0:child:1", verified.evidenceId()), second.evidenceIds());
        assertTrue(result.answer().contains("PostgreSQL supports logical replication [1]"));
        assertTrue(result.answer().contains("项目使用 PostgreSQL 存储事件 [2][1]"));
        assertFalse(result.answer().contains(AnswerCitations.UNSUPPORTED_MARK));
        assertEquals(2, result.sources().size());
    }

    @Test
    void abstractSummaryKeepsItsCitationAndRecordsLowOverlap() {
        var available = AnswerCitations.citableSources(List.of(), List.of(localHit), mapper);

        var result = AnswerCitations.assemble(List.of(
                new AnswerCitations.Claim("两者可以一起使用", List.of("design.md:parent:0:child:1"))),
                "", available);

        assertEquals(0, result.unsupportedClaims());
        assertEquals(1, result.mismatchedCitations());
        assertEquals(ClaimTextCheck.UNMATCHED, result.claims().get(0).textCheck());
        assertTrue(result.claims().get(0).supported());
        assertEquals(List.of(localHit.id()), result.claims().get(0).evidenceIds());
        assertTrue(result.answer().startsWith("两者可以一起使用 [1]"));
        assertFalse(result.answer().contains(AnswerCitations.UNSUPPORTED_MARK));
    }

    @Test
    void conversionKeepsBothPremisesDeduplicatesIdsAndRejectsUnknownCitation() {
        String localId = "ops-manual:parent:1:child:0";
        String webId = "W-timeout";
        var available = List.of(
                new AnswerCitations.SourceRef(localId, "LOCAL", "网页核查预算", "",
                        "每个 URL 的正文抓取超时上限是 10 秒。"),
                new AnswerCitations.SourceRef(webId, "WEB", "Jsoup Connection", "https://jsoup.org/apidocs/",
                        "timeout(int millis) sets the maximum duration in milliseconds. A timeout of zero is infinite."));
        String claim = "C：由于手册上限为 10 秒，而 timeout 参数使用毫秒，因此换算为 10 × 1000 = 10000 毫秒，"
                + "应向 timeout 传入 10000，即 timeout(10000)。";

        var result = AnswerCitations.assemble(List.of(new AnswerCitations.Claim(claim,
                List.of(localId, webId, localId, "W-missing"))), "", available);

        assertEquals(List.of(localId, webId), result.claims().get(0).evidenceIds());
        assertEquals(List.of(localId), result.claims().get(0).mismatchedEvidenceIds());
        assertEquals(List.of("W-missing"), result.claims().get(0).invalidEvidenceIds());
        assertEquals(1, result.mismatchedCitations());
        assertEquals(1, result.invalidCitations());
        assertEquals(0, result.unsupportedClaims());
        assertEquals(2, result.sources().size());
        assertTrue(result.answer().startsWith(claim + " [1][2]"), result.answer());
        assertFalse(result.answer().contains(AnswerCitations.UNSUPPORTED_MARK));
    }

    @Test
    void sourcesWithOnlyAnIdOrUrlCannotSupportACitation() {
        var urlOnly = new AiSearchService.WebSource("只有链接", "https://example.org/url-only", "", "");
        var available = AnswerCitations.citableSources(List.of(urlOnly), List.of(Map.of(
                "id", "empty-local", "text", "", "parentText", " \n ")), mapper);
        assertTrue(available.isEmpty());
        var result = AnswerCitations.assemble(List.of(
                new AnswerCitations.Claim("只有编号不能作为证据", List.of("empty-local")),
                new AnswerCitations.Claim("只有 URL 不能作为证据", List.of(urlOnly.url()))),
                "", available);

        assertEquals(2, result.unsupportedClaims());
        assertEquals(2, result.invalidCitations());
        assertTrue(result.sources().isEmpty());
        assertEquals(0, result.mismatchedCitations());
    }

    @Test
    void assembleAlsoRejectsExplicitSourceReferencesWithoutReadableText() {
        var result = AnswerCitations.assemble(List.of(
                new AnswerCitations.Claim("标题不是正文证据", List.of("W-title-only"))), "",
                List.of(new AnswerCitations.SourceRef("W-title-only", "WEB", "标题", "https://example.org/")));

        assertEquals(List.of("W-title-only"), result.claims().get(0).invalidEvidenceIds());
        assertEquals(1, result.unsupportedClaims());
        assertTrue(result.sources().isEmpty());
    }

    @Test
    void claimThatCannotBeComparedKeepsItsCitation() {
        var available = AnswerCitations.citableSources(List.of(verified), List.of(), mapper);

        var result = AnswerCitations.assemble(List.of(
                new AnswerCitations.Claim("它面向开发者", List.of(verified.evidenceId()))), "", available);

        assertEquals(0, result.unsupportedClaims());
        assertEquals(ClaimTextCheck.NOT_CHECKED, result.claims().get(0).textCheck());
        assertTrue(result.answer().startsWith("它面向开发者 [1]"));
    }

    @Test
    void evidenceTextIsNotSerializedIntoResponses() throws Exception {
        var available = AnswerCitations.citableSources(List.of(verified), List.of(), mapper);

        String json = mapper.writeValueAsString(available);

        assertFalse(json.contains("agentic AI framework"), json);
        assertTrue(json.contains(verified.evidenceId()), json);
    }

    @Test
    void emptyClaimsWithOnlyUnresolvedStillProduceAnAnswer() {
        var result = AnswerCitations.assemble(
                java.util.Arrays.asList(null, new AnswerCitations.Claim("  ", List.of())),
                "没有找到可用证据。", List.of());

        assertEquals("未能确认：没有找到可用证据。", result.answer());
        assertTrue(result.claims().isEmpty());
        assertEquals("", AnswerCitations.assemble(null, null, null).answer());
    }

    @Test
    void citableSourcesAcceptsSerializedStateValues() {
        Object webFromState = mapper.convertValue(List.of(verified), List.class);
        Object localFromState = mapper.convertValue(List.of(localHit), List.class);

        var available = AnswerCitations.citableSources(webFromState, localFromState, mapper);

        assertEquals(2, available.size());
        assertEquals("WEB", available.get(0).kind());
        assertEquals("LOCAL", available.get(1).kind());
        assertTrue(AnswerCitations.citableSources(null, "not a list", mapper).isEmpty());
    }
}
