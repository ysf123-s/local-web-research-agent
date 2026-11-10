package com.dataresearch.agent.service;

import com.dataresearch.agent.context.ConversationEventStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;

import java.util.List;
import java.util.Map;

import static com.dataresearch.agent.support.ChatResponses.of;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ResearchTaskEvidenceEvaluatorTest {

    @Test
    void allowsCheckingAUrlFoundByAnotherTaskInTheSameBatch() {
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        ChatClient client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        when(builder.build()).thenReturn(client);
        when(client.prompt().user(anyString()).call().chatResponse()).thenReturn(of("""
                {"evaluations":[
                  {"taskId":"T1","status":"SUPPORTED","reason":"已有事实","followUpQuery":"","sourceUrlsToCheck":[]},
                  {"taskId":"T2","status":"INSUFFICIENT","reason":"借用 T1 网页补足条件","followUpQuery":"",
                   "sourceUrlsToCheck":["https://example.org/official#details"]}
                ]}
                """));
        var official = new AiSearchService.WebSource("official", "https://example.org/official",
                "partial official facts", "");
        var other = new AiSearchService.WebSource("other", "https://example.org/other", "unrelated", "");
        var evaluator = new ResearchTaskEvidenceEvaluator(builder, new ObjectMapper(), 1,
                mock(ConversationEventStore.class));

        var result = evaluator.evaluate(List.of(webFinding("T1", List.of(official)),
                webFinding("T2", List.of(other))), "thread", "turn");

        assertEquals(List.of("https://example.org/official#details"), result.get("T2").sourceUrlsToCheck());
    }

    @Test
    void recordsTheRejectedUrlAndPassesTheSpecificErrorToTheRetry() {
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        ChatClient client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        ConversationEventStore events = mock(ConversationEventStore.class);
        when(builder.build()).thenReturn(client);
        when(client.prompt().user(anyString()).call().chatResponse()).thenReturn(
                of("""
                {"evaluations":[{"taskId":"T1","status":"INSUFFICIENT","reason":"需要补读","followUpQuery":"",
                  "sourceUrlsToCheck":["https://example.org/not-returned"]}]}
                """), of("""
                {"evaluations":[{"taskId":"T1","status":"INSUFFICIENT","reason":"只选择有效候选","followUpQuery":"",
                  "sourceUrlsToCheck":["https://example.org/official"]}]}
                """));
        var evaluator = new ResearchTaskEvidenceEvaluator(builder, new ObjectMapper(), 2, events);
        var official = new AiSearchService.WebSource("official", "https://example.org/official", "partial", "");
        clearInvocations(client.prompt());

        evaluator.evaluate(List.of(webFinding("T1", List.of(official))), "thread", "turn");

        ArgumentCaptor<String> prompts = ArgumentCaptor.forClass(String.class);
        verify(client.prompt(), times(2)).user(prompts.capture());
        assertFalse(prompts.getAllValues().get(0).contains("https://example.org/not-returned"));
        assertTrue(prompts.getAllValues().get(1).contains("https://example.org/not-returned"));
        assertTrue(prompts.getAllValues().get(1).contains("https://example.org/official"));
        assertTrue(prompts.getAllValues().get(1).contains("taskId=T1"));
        ArgumentCaptor<String> errors = ArgumentCaptor.forClass(String.class);
        verify(events).appendLlmResult(eq("thread"), eq("turn"), anyString(),
                eq("PARSE_FAILED"), anyLong(), any(), errors.capture());
        assertTrue(errors.getValue().contains("https://example.org/not-returned"));
        assertTrue(errors.getValue().contains("taskId=T1"));
    }

    @Test
    void acceptsReadableEvidenceIdsFromAnotherTaskWithoutRequestingARead() {
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        ChatClient client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        when(builder.build()).thenReturn(client);
        var source = new AiSearchService.WebSource("official", "https://example.org/official", "The value is 25.", "");
        when(client.prompt().user(anyString()).call().chatResponse()).thenReturn(of("""
                {"evaluations":[
                  {"taskId":"T1","status":"SUPPORTED","reason":"自己的资料足够","followUpQuery":"",
                   "sourceUrlsToCheck":[],"webEvidenceIdsToUse":[]},
                  {"taskId":"T2","status":"SUPPORTED","reason":"借用同批 API 片段","followUpQuery":"",
                   "sourceUrlsToCheck":[],"webEvidenceIdsToUse":["%s"]}
                ]}
                """.formatted(source.evidenceId())));
        var evaluator = new ResearchTaskEvidenceEvaluator(builder, new ObjectMapper(), 1,
                mock(ConversationEventStore.class));

        var result = evaluator.evaluate(List.of(webFinding("T1", List.of(source)),
                webFinding("T2", List.of())), "thread", "turn");

        assertEquals(List.of(source.evidenceId()), result.get("T2").webEvidenceIdsToUse());
        assertTrue(result.get("T2").sourceUrlsToCheck().isEmpty());
    }

    @Test
    void rejectsInventedEvidenceIdsAndNamesThemInTheRetryFeedback() {
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        ChatClient client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        when(builder.build()).thenReturn(client);
        var source = new AiSearchService.WebSource("official", "https://example.org/official", "fact", "");
        when(client.prompt().user(anyString()).call().chatResponse()).thenReturn(
                of("""
                {"evaluations":[{"taskId":"T1","status":"SUPPORTED","reason":"fact","followUpQuery":"",
                  "sourceUrlsToCheck":[],"webEvidenceIdsToUse":["W-invented"]}]}
                """), of("""
                {"evaluations":[{"taskId":"T1","status":"SUPPORTED","reason":"fact","followUpQuery":"",
                  "sourceUrlsToCheck":[],"webEvidenceIdsToUse":["%s"]}]}
                """.formatted(source.evidenceId())));
        var evaluator = new ResearchTaskEvidenceEvaluator(builder, new ObjectMapper(), 2,
                mock(ConversationEventStore.class));
        clearInvocations(client.prompt());

        var result = evaluator.evaluate(List.of(webFinding("T1", List.of(source))), "thread", "turn");

        assertEquals(List.of(source.evidenceId()), result.get("T1").webEvidenceIdsToUse());
        ArgumentCaptor<String> prompts = ArgumentCaptor.forClass(String.class);
        verify(client.prompt(), times(2)).user(prompts.capture());
        assertTrue(prompts.getAllValues().get(1).contains("W-invented"));
        assertTrue(prompts.getAllValues().get(1).contains(source.evidenceId()));
    }

    @Test
    void doesNotAllowRecheckingFetchedOrFailedCandidatesFromAnotherTask() {
        var fetched = AiSearchService.WebSource.verified("fetched", "https://example.org/fetched", "", "", "fact");
        var failed = new AiSearchService.WebSource("failed", "https://example.org/failed", "partial fact", "")
                .failed("unavailable");
        for (var excluded : List.of(fetched, failed)) {
            ChatClient.Builder builder = mock(ChatClient.Builder.class);
            ChatClient client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
            when(builder.build()).thenReturn(client);
            when(client.prompt().user(anyString()).call().chatResponse()).thenReturn(of("""
                    {"evaluations":[
                      {"taskId":"T1","status":"SUPPORTED","reason":"fact","followUpQuery":""},
                      {"taskId":"T2","status":"INSUFFICIENT","reason":"need read","followUpQuery":"",
                       "sourceUrlsToCheck":["%s"]}
                    ]}
                    """.formatted(excluded.url())));
            var evaluator = new ResearchTaskEvidenceEvaluator(builder, new ObjectMapper(), 1,
                    mock(ConversationEventStore.class));

            var failure = assertThrows(IllegalStateException.class, () -> evaluator.evaluate(
                    List.of(webFinding("T1", List.of(excluded)), webFinding("T2", List.of())), "thread", "turn"));

            assertTrue(failure.getCause().getMessage().contains("taskId=T2"));
            assertTrue(failure.getCause().getMessage().contains(excluded.url()));
        }
    }

    @Test
    void keepsLocalDataTasksFromUsingSharedWebEvidence() {
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        ChatClient client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        when(builder.build()).thenReturn(client);
        var source = new AiSearchService.WebSource("official", "https://example.org/official", "fact", "");
        when(client.prompt().user(anyString()).call().chatResponse()).thenReturn(of("""
                {"evaluations":[
                  {"taskId":"T1","status":"SUPPORTED","reason":"fact","followUpQuery":""},
                  {"taskId":"T2","status":"SUPPORTED","reason":"borrow","followUpQuery":"",
                   "webEvidenceIdsToUse":["%s"]}
                ]}
                """.formatted(source.evidenceId())));
        var evaluator = new ResearchTaskEvidenceEvaluator(builder, new ObjectMapper(), 1,
                mock(ConversationEventStore.class));

        var failure = assertThrows(IllegalStateException.class, () -> evaluator.evaluate(
                List.of(webFinding("T1", List.of(source)), finding("T2", "LOCAL_DATA")), "thread", "turn"));

        assertTrue(failure.getCause().getMessage().contains("LOCAL_DATA"));
    }

    @Test
    void includesFetchedBodiesBeyondTheFirstFourCandidatesWithoutExpandingTheLimit() throws Exception {
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        ChatClient client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        ConversationEventStore eventStore = mock(ConversationEventStore.class);
        when(builder.build()).thenReturn(client);
        when(client.prompt().user(anyString()).call().chatResponse()).thenReturn(of("""
                {"evaluations":[
                  {"taskId":"T1","status":"SUPPORTED","reason":"正文满足条件","followUpQuery":""}
                ]}
                """));
        List<AiSearchService.WebSource> sources = List.of(
                new AiSearchService.WebSource("candidate-1", "https://example.org/1", "snippet-1", ""),
                new AiSearchService.WebSource("candidate-2", "https://example.org/2", "snippet-2", ""),
                new AiSearchService.WebSource("candidate-3", "https://example.org/3", "snippet-3", ""),
                new AiSearchService.WebSource("candidate-4", "https://example.org/4", "snippet-4", ""),
                new AiSearchService.WebSource("candidate-5", "https://example.org/5", "snippet-5", ""),
                AiSearchService.WebSource.verified("fetched-1", "https://example.org/6", "", "",
                        "First fetched body answers the question."),
                AiSearchService.WebSource.verified("fetched-2", "https://example.org/7", "", "",
                        "Second fetched body confirms the answer."));
        ResearchTaskScheduler.ResearchFinding finding = new ResearchTaskScheduler.ResearchFinding(
                "T1", "question", "WEB", List.of(), "criteria", "SUCCEEDED", "PRESENT", "",
                List.of(), "", sources, "", 0, 1, 1);
        ObjectMapper mapper = new ObjectMapper();
        ResearchTaskEvidenceEvaluator evaluator =
                new ResearchTaskEvidenceEvaluator(builder, mapper, eventStore);

        clearInvocations(client.prompt());
        evaluator.evaluate(List.of(finding), "thread-1", "turn-1");

        // 捕获实际的大模型输入，避免用重复实现的选择算法替代验证。
        JsonNode evidence = renderedWebEvidence(client, mapper);

        assertEquals(4, evidence.size());
        assertEquals("fetched-1", evidence.get(0).path("title").asText());
        assertEquals("fetched-2", evidence.get(1).path("title").asText());
        for (int i = 0; i < 2; i++) {
            assertEquals("FETCHED", evidence.get(i).path("fetchStatus").asText());
            assertEquals(sources.get(i + 5).content(), evidence.get(i).path("content").asText());
            assertEquals(sources.get(i + 5).evidenceId(), evidence.get(i).path("evidenceId").asText());
        }
        assertEquals("candidate-1", evidence.get(2).path("title").asText());
        assertEquals("candidate-2", evidence.get(3).path("title").asText());
        assertEquals("snippet-1", evidence.get(2).path("content").asText());
        assertEquals("SEARCH_API_FRAGMENT", evidence.get(2).path("evidenceOrigin").asText());
        assertEquals(sources, finding.webEvidence());
    }

    @Test
    void preservesTheBoundedFetchedPassagesBeyond1200Characters() throws Exception {
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        ChatClient client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        ConversationEventStore eventStore = mock(ConversationEventStore.class);
        when(builder.build()).thenReturn(client);
        when(client.prompt().user(anyString()).call().chatResponse()).thenReturn(of("""
                {"evaluations":[
                  {"taskId":"T1","status":"SUPPORTED","reason":"完整片段满足条件","followUpQuery":""}
                ]}
                """));
        String conclusion = "Repeatable Read: successive SELECT commands use the same snapshot "
                + "and cannot see later commits from other transactions.";
        String rawText = "Read Committed discusses snapshots and SELECT visibility. ".repeat(30)
                + "\n" + "Transaction isolation describes concurrent commits and SELECT commands. ".repeat(30)
                + "\n" + conclusion;
        String selected = WebPageFetcher.extractEvidenceFromText(rawText, "Repeatable Read SELECT");
        assertTrue(selected.length() > 1200 && selected.length() <= 2102);
        assertTrue(selected.endsWith(conclusion));
        AiSearchService.WebSource source = AiSearchService.WebSource.verified(
                "isolation", "https://example.org/isolation", "", "", selected);
        ResearchTaskScheduler.ResearchFinding finding = new ResearchTaskScheduler.ResearchFinding(
                "T1", "Repeatable Read SELECT", "WEB", List.of(), "snapshot visibility",
                "SUCCEEDED", "PRESENT", "", List.of(), "", List.of(source), "", 0, 1, 1);
        ObjectMapper mapper = new ObjectMapper();
        ResearchTaskEvidenceEvaluator evaluator =
                new ResearchTaskEvidenceEvaluator(builder, mapper, eventStore);
        clearInvocations(client.prompt());

        evaluator.evaluate(List.of(finding), "thread-1", "turn-1");

        JsonNode evidence = renderedWebEvidence(client, mapper);
        assertEquals(selected, evidence.get(0).path("content").asText());
        assertEquals(source.evidenceId(), evidence.get(0).path("evidenceId").asText());
    }

    @Test
    void parsesOneBatchAndReturnsOneDecisionPerTask() {
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        ChatClient client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        ConversationEventStore eventStore = mock(ConversationEventStore.class);
        when(builder.build()).thenReturn(client);
        when(client.prompt().user(anyString()).call().chatResponse()).thenReturn(of("""
                {"evaluations":[
                  {"taskId":"T1","status":"SUPPORTED","reason":"网页摘录明确回答了问题","followUpQuery":""},
                  {"taskId":"T2","status":"CONFLICT","reason":"两个来源给出不同日期","followUpQuery":"官方来源 原始日期"}
                ]}
                """));

        ResearchTaskEvidenceEvaluator evaluator =
                new ResearchTaskEvidenceEvaluator(builder, new ObjectMapper(), eventStore);
        List<ResearchTaskScheduler.ResearchFinding> findings = List.of(
                finding("T1", "WEB"), finding("T2", "WEB"));

        Map<String, ResearchTaskEvidenceEvaluator.Evaluation> result =
                evaluator.evaluate(findings, "thread-1", "turn-1");

        assertEquals("SUPPORTED", result.get("T1").status());
        assertEquals("CONFLICT", result.get("T2").status());
        assertEquals("官方来源 原始日期", result.get("T2").followUpQuery());
        verify(eventStore).appendLlmCall(eq("thread-1"), eq("turn-1"), anyString(),
                eq("ResearchTaskEvidenceEvaluator"), eq(1));
        verify(eventStore).appendLlmResult(eq("thread-1"), eq("turn-1"), anyString(),
                eq("OK"), anyLong(), any(), isNull());
    }

    @Test
    void retriesWhenTheFirstEvaluationResponseIsInvalid() {
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        ChatClient client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        ConversationEventStore eventStore = mock(ConversationEventStore.class);
        when(builder.build()).thenReturn(client);
        when(client.prompt().user(anyString()).call().chatResponse()).thenReturn(
                of("not valid json"),
                of("""
                {"evaluations":[
                  {"taskId":"T1","status":"SUPPORTED","reason":"证据满足条件","followUpQuery":""}
                ]}
                """));

        ResearchTaskEvidenceEvaluator evaluator =
                new ResearchTaskEvidenceEvaluator(builder, new ObjectMapper(), eventStore);

        Map<String, ResearchTaskEvidenceEvaluator.Evaluation> result =
                evaluator.evaluate(List.of(finding("T1", "WEB")), "thread-1", "turn-1");

        assertEquals("SUPPORTED", result.get("T1").status());
        // 失败的第一次尝试必须留下痕迹，否则重试次数在事件流里查不出来。
        verify(eventStore, times(2)).appendLlmCall(eq("thread-1"), eq("turn-1"), anyString(),
                eq("ResearchTaskEvidenceEvaluator"), anyInt());
        verify(eventStore).appendLlmResult(eq("thread-1"), eq("turn-1"), anyString(),
                eq("PARSE_FAILED"), anyLong(), any(), anyString());
        verify(eventStore).appendLlmResult(eq("thread-1"), eq("turn-1"), anyString(),
                eq("OK"), anyLong(), any(), isNull());
    }

    private JsonNode renderedWebEvidence(ChatClient client, ObjectMapper mapper) throws Exception {
        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(client.prompt()).user(prompt.capture());
        String rendered = prompt.getValue().replace("\r\n", "\n");
        int start = rendered.indexOf('[', rendered.indexOf("# 待验收任务及证据"));
        int end = rendered.indexOf("\n\nsourceUrlsToCheck", start);
        return mapper.readTree(rendered.substring(start, end)).get(0).get("webEvidence");
    }

    private ResearchTaskScheduler.ResearchFinding finding(String id, String source) {
        return new ResearchTaskScheduler.ResearchFinding(
                id, "question", source, List.of(), "criteria", "SUCCEEDED", "PRESENT", "",
                List.of(), "candidate answer",
                List.of(new AiSearchService.WebSource(
                        "source", "https://example.org", "evidence excerpt", "")), "");
    }

    private ResearchTaskScheduler.ResearchFinding webFinding(String id, List<AiSearchService.WebSource> sources) {
        return new ResearchTaskScheduler.ResearchFinding(id, "question", "WEB", List.of(), "criteria",
                "SUCCEEDED", "PRESENT", "", List.of(), "", sources, "", 0, 1, 0);
    }
}
