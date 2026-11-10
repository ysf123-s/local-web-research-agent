package com.dataresearch.agent.service;

import com.dataresearch.agent.context.ModelInputBudget;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.prompt.PromptTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class EvidenceInputTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final ModelInputBudget budget = ModelInputBudget.standalone();
    private final PromptTemplate template = new PromptTemplate("""
            QUESTION
            {question}
            LOCAL
            {localEvidence}
            WEB
            {webEvidence}
            FINDINGS
            {researchFindings}
            UNRESOLVED
            {unresolvedFindings}
            ANSWER
            {webAnswer}
            """);

    @Test
    void selectsRelevantOriginalWindowsAndKeepsSourceIdentityAndOriginalState() throws Exception {
        String body = "irrelevant filler. ".repeat(5000) + "\nrelease date confirmed 2026-10-08; stable release.\n"
                + "unrelated footer. ".repeat(2000);
        var source = new AiSearchService.WebSource("official release", "https://example.org/release", body, "2026-10-08");
        var raw = mapper.convertValue(source, Map.class);
        String before = mapper.writeValueAsString(raw);
        var view = input(List.of(), List.of(raw), List.of());
        String prompt = view.fit(template, Map.of("question", "release date", "webAnswer", ""), 900);
        assertTrue(budget.userTokens(prompt) <= 900);
        assertTrue(prompt.contains("release date confirmed 2026-10-08"), prompt);
        assertTrue(prompt.contains("省略"));
        assertTrue(prompt.contains(source.evidenceId()));
        assertTrue(prompt.contains(source.url()));
        assertTrue(prompt.contains(source.publishedAt()));
        assertEquals(before, mapper.writeValueAsString(raw));
        assertEquals(body, source.evidenceText());
    }

    @Test
    void omitsInternalMetadataAndDoesNotDuplicateChildTextAlreadyInParent() {
        var hit = new HybridRetrievalService.RetrievalHit("L1", "unique child text", "P1", "manual",
                "before unique child text after", Map.of("sourceId", "manual.pdf", "publishedAt", "2026-10-08",
                "internal", "huge irrelevant metadata".repeat(1000)), 1, List.of("DENSE"));
        var view = input(List.of(hit, hit), List.of(), List.of());
        String prompt = view.fit(template, Map.of("question", "release date", "webAnswer", ""), 1500);
        assertEquals(1, prompt.split("unique child text", -1).length - 1);
        assertFalse(prompt.contains("internal"));
        assertFalse(prompt.contains("fusionScore"));
        assertTrue(prompt.contains("manual.pdf"));
        assertTrue(prompt.contains("2026-10-08"));
        assertEquals(java.util.Set.of("L1"), view.visibleIds());
    }

    @Test
    void droppedSourcesCannotLeaveDanglingTaskReferences() throws Exception {
        List<AiSearchService.WebSource> sources = new ArrayList<>();
        for (int i = 0; i < 30; i++) sources.add(new AiSearchService.WebSource("official " + i,
                "https://example.org/" + "source-path-".repeat(25) + i, "release date confirmed", "2026-10-08"));
        var finding = new ResearchTaskScheduler.ResearchFinding("T1", "release date", "WEB", List.of(),
                "confirm date", "SUCCEEDED", "SUPPORTED", "", List.of(), "", sources, "");
        var view = input(List.of(), sources, List.of(finding));
        String prompt = view.fit(template, Map.of("question", "release date", "webAnswer", ""), 1500);
        assertTrue(budget.userTokens(prompt) <= 1500);
        assertTrue(view.visibleIds().size() < sources.size());
        JsonNode web = section(prompt, "WEB");
        JsonNode findings = section(prompt, "FINDINGS");
        var provided = new java.util.HashSet<String>();
        web.forEach(item -> provided.add(item.path("evidenceId").asText()));
        findings.get(0).path("webEvidenceIds").forEach(id -> assertTrue(provided.contains(id.asText())));
        assertTrue(findings.get(0).path("evidenceOmitted").asBoolean());
        assertTrue(prompt.contains("部分证据未展示"));
        assertEquals(30, finding.webEvidence().size());
        assertEquals(provided, view.visibleIds());
    }

    @Test
    void oversizedQuestionFailsWithoutSilentlyTruncatingIt() {
        var view = input(List.of(), List.of(), List.of());
        assertThrows(ModelInputBudget.Exceeded.class, () -> view.fit(template,
                Map.of("question", "large user question ".repeat(2000), "webAnswer", ""), 300));
    }

    private JsonNode section(String input, String name) throws Exception {
        input = input.replace("\r\n", "\n");
        return mapper.readTree(input.substring(input.indexOf(name + "\n") + name.length() + 1).split("\n", 2)[0]);
    }

    private EvidenceInput input(Object local, Object web, Object findings) {
        return new EvidenceInput(mapper, budget, "release date", local, web, findings, List.of(), true);
    }
}
