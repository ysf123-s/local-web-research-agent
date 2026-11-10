package com.dataresearch.agent.service;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.dataresearch.agent.Node.EvidenceGateNode;
import com.dataresearch.agent.Node.FinalAnswerNode;
import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.context.WorkingContext;
import com.dataresearch.agent.support.BudgetedPrompts;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.tokenizer.JTokkitTokenCountEstimator;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.dataresearch.agent.support.ChatResponses.of;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EvidencePromptDeduplicationTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final AiSearchService.WebSource web = new AiSearchService.WebSource("official",
            "https://example.org/page", "UNIQUE_WEB_BODY release date September 29, 2026.", "");
    private final HybridRetrievalService.RetrievalHit local = new HybridRetrievalService.RetrievalHit(
            "L1", "UNIQUE_LOCAL_BODY", "parent", "manual", "UNIQUE_PARENT_BODY",
            Map.of(), 1.0, List.of("DENSE"));

    @Test
    void gateSendsSharedBodiesOnceAndRetainsBothTaskReferences() throws Exception {
        String prompt = gatePrompt(sharedState());
        assertSingleBodiesAndTaskReferences(prompt);
    }

    @Test
    void finalAnswerSendsSharedBodiesOnceAndStillResolvesCitations() throws Exception {
        String prompt = answerPrompt(sharedState(), List.of(Map.of(
                "text", "Release date September 29, 2026.", "evidenceIds", List.of(web.evidenceId()))));
        assertSingleBodiesAndTaskReferences(prompt);
    }

    @Test
    @EnabledIfSystemProperty(named = "research.evidence-replay-file", matches = ".+")
    @SuppressWarnings("unchecked")
    void replaysExistingRealDeepEvidenceThroughBothPromptBuilders() throws Exception {
        var state = mapper.readValue(Files.readString(Path.of(
                System.getProperty("research.evidence-replay-file"))), Map.class);
        state.put("thread_id", "evidence-replay");
        state.put("turn_id", "replay");
        state.put("current_user_event_id", 1L);
        state.put("input", "Compare the snapshot rules using the provided official PostgreSQL evidence.");
        List<AiSearchService.WebSource> sources = ((List<?>) state.get("web_evidence")).stream()
                .map(source -> mapper.convertValue(source, AiSearchService.WebSource.class)).toList();
        // 在模拟模型回答中引用已保存的证据，确认每个原始编号仍能找到对应来源，
        // 该检查不依赖历史回答的措辞或关键词重合度分数。
        List<Map<String, Object>> claims = sources.stream().map(source -> Map.<String, Object>of(
                "text", source.evidenceText().substring(0, Math.min(160, source.evidenceText().length())),
                "evidenceIds", List.of(source.evidenceId()))).toList();
        String gate = gatePrompt(state);
        String answer = answerPrompt(state, claims);
        var estimator = new JTokkitTokenCountEstimator();
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("evidenceCount", sources.size());
        report.put("gatePromptCharacters", gate.length());
        report.put("answerPromptCharacters", answer.length());
        report.put("gateEstimatedInputTokens", estimator.estimate(gate));
        report.put("answerEstimatedInputTokens", estimator.estimate(answer));
        report.put("gateBodyOccurrences", sources.stream()
                .map(source -> count(gate, mapper.valueToTree(source.evidenceText()).toString())).toList());
        report.put("answerBodyOccurrences", sources.stream()
                .map(source -> count(answer, mapper.valueToTree(source.evidenceText()).toString())).toList());
        String reportFile = System.getProperty("research.evidence-replay-report");
        if (reportFile != null) Files.writeString(Path.of(reportFile), mapper.writeValueAsString(report));
        System.out.println("EVIDENCE_REPLAY " + mapper.writeValueAsString(report));
        for (AiSearchService.WebSource source : sources) {
            String encodedBody = mapper.valueToTree(source.evidenceText()).toString();
            assertEquals(1, count(gate, encodedBody), source.evidenceId());
            assertEquals(1, count(answer, encodedBody), source.evidenceId());
        }
        assertTrue(gate.contains("webEvidenceIds"));
        assertTrue(answer.contains("webEvidenceIds"));
    }

    private Map<String, Object> sharedState() throws Exception {
        var first = finding("T1");
        var second = finding("T2");
        Map<String, Object> state = new HashMap<>(Map.of(
                "research_mode", "DEEP", "route", "BOTH", "input", "Find the release date.",
                "thread_id", "thread", "turn_id", "turn", "current_user_event_id", 1L,
                "supported_findings", List.of(first, second), "retrieval_hits", List.of(local, local),
                "web_evidence", List.of(web, web)));
        // 真实保存点携带的是 JSON Map，而不是原来的 record 实例。
        return mapper.readValue(mapper.writeValueAsString(state), Map.class);
    }

    private ResearchTaskScheduler.ResearchFinding finding(String taskId) {
        return new ResearchTaskScheduler.ResearchFinding(taskId, "Find release date " + taskId, "BOTH", List.of(),
                "Confirm release date", "SUCCEEDED", "SUPPORTED", "", List.of(local), "", List.of(web), "");
    }

    private String gatePrompt(Map<String, Object> state) {
        var builder = mock(ChatClient.Builder.class);
        var client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        when(builder.build()).thenReturn(client);
        when(client.prompt().user(anyString()).call().chatResponse()).thenReturn(of("""
                {"status":"SUFFICIENT","reason":"Evidence covers all tasks.","followUpQuery":"",
                 "taskRepairs":[],"sourceUrlsToCheck":[]}
                """));
        clearInvocations(client.prompt());
        var updates = new EvidenceGateNode(builder, mapper, 2,
                new WebSourceCheckService(mock(WebPageFetcher.class)), mock(ConversationEventStore.class))
                .apply(new OverAllState(state));
        assertEquals("SUFFICIENT", updates.get("evidence_status"));
        assertEquals("FINAL", updates.get("evidence_next"));
        var prompt = ArgumentCaptor.forClass(String.class);
        verify(client.prompt()).user(prompt.capture());
        return prompt.getValue();
    }

    @SuppressWarnings("unchecked")
    private String answerPrompt(Map<String, Object> state, List<Map<String, Object>> claims) throws Exception {
        var builder = mock(ChatClient.Builder.class);
        var client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        when(builder.build()).thenReturn(client);
        when(client.prompt(any(Prompt.class)).call().chatResponse()).thenReturn(
                of(mapper.writeValueAsString(Map.of("claims", claims, "unresolved", ""))));
        var working = mock(WorkingContext.class);
        BudgetedPrompts.withoutHistory(working);
        clearInvocations(client);
        var events = mock(ConversationEventStore.class);
        when(events.saveFinalAnswer(anyString(), anyString(), anyLong(), any())).thenAnswer(invocation -> invocation.getArgument(3));
        var updates = new FinalAnswerNode(builder, working, events, mapper)
                .apply(new OverAllState(state));
        assertEquals("SUCCESS", updates.get("execution_status"));
        assertEquals(0, updates.get("answer_invalid_citations"));
        assertEquals(0, updates.get("answer_mismatched_citations"));
        assertEquals(0, updates.get("answer_unsupported_claims"));
        long citedIds = claims.stream().flatMap(claim -> ((List<?>) claim.get("evidenceIds")).stream())
                .distinct().count();
        assertEquals(citedIds, ((List<?>) updates.get("answer_sources")).size());
        var prompt = ArgumentCaptor.forClass(Prompt.class);
        verify(client).prompt(prompt.capture());
        return prompt.getValue().getContents();
    }

    private void assertSingleBodiesAndTaskReferences(String prompt) {
        assertEquals(1, count(prompt, web.evidenceText()));
        assertEquals(1, count(prompt, local.text()));
        assertEquals(1, count(prompt, local.parentText()));
        assertEquals(2, count(prompt, "\"localEvidenceIds\":[\"L1\"]"));
        assertEquals(2, count(prompt, "\"webEvidenceIds\":[\"" + web.evidenceId() + "\"]"));
        assertTrue(prompt.contains("T1") && prompt.contains("T2"));
    }

    private static int count(String text, String fragment) {
        int matches = 0;
        for (int position = 0; (position = text.indexOf(fragment, position)) >= 0; position += fragment.length()) {
            matches++;
        }
        return matches;
    }
}
