package com.dataresearch.agent.service;

import com.dataresearch.agent.context.ConversationEventStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.dataresearch.agent.support.ChatResponses.of;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 输出校验与实际提供的证据保持一致；同批任务仍可共享已展示来源。 */
class ResearchTaskEvidenceVisibilityTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final ChatClient.Builder builder = mock(ChatClient.Builder.class);
    private final ChatClient client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
    private final ConversationEventStore events = mock(ConversationEventStore.class);

    @BeforeEach
    void setUp() { when(builder.build()).thenReturn(client); }

    @ParameterizedTest
    @ValueSource(strings = {"ID", "URL"})
    void rejectsTheFifthUnshownSourceAndRetriesUsingOnlyShownChoices(String choice) throws Exception {
        List<AiSearchService.WebSource> sources = sources();
        var hidden = sources.get(4);
        var shown = sources.get(0);
        when(client.prompt().user(anyString()).call().chatResponse()).thenReturn(
                of(output("T1", hidden, choice)), of(output("T1", shown, choice)));
        clearInvocations(client.prompt());

        var result = evaluator().evaluate(List.of(finding("T1", sources)), "thread", "turn");

        var inputs = ArgumentCaptor.forClass(String.class);
        verify(client.prompt(), times(2)).user(inputs.capture());
        JsonNode task = tasks(inputs.getAllValues().get(0)).get(0);
        assertEquals(4, task.path("webEvidence").size());
        assertFalse(inputs.getAllValues().get(0).contains(hidden.evidenceId()));
        assertFalse(inputs.getAllValues().get(0).contains(hidden.url()));
        if ("ID".equals(choice)) assertEquals(List.of(shown.evidenceId()), result.get("T1").webEvidenceIdsToUse());
        else assertEquals(List.of(shown.url()), result.get("T1").sourceUrlsToCheck());
        var failures = ArgumentCaptor.forClass(String.class);
        verify(events).appendLlmResult(eq("thread"), eq("turn"), anyString(), eq("PARSE_FAILED"),
                anyLong(), any(), failures.capture());
        String error = failures.getValue();
        // 拒绝项可以出现在错误中，但“可选列表”不得把隐藏的资料编号重新放入重试输入。
        String allowed = error.substring(error.indexOf("可选 "));
        assertFalse(allowed.contains(hidden.evidenceId()));
        assertFalse(allowed.contains(hidden.url()));
        assertTrue(allowed.contains("ID".equals(choice) ? shown.evidenceId() : shown.url()));
        assertEquals(5, sources.size());
    }

    @ParameterizedTest
    @ValueSource(strings = {"ID", "URL"})
    void repeatedSelectionsOfAnUnshownSourceCannotPassValidation(String choice) throws Exception {
        List<AiSearchService.WebSource> sources = sources();
        when(client.prompt().user(anyString()).call().chatResponse())
                .thenReturn(of(output("T1", sources.get(4), choice)));
        clearInvocations(client.prompt());
        var failure = assertThrows(IllegalStateException.class,
                () -> evaluator().evaluate(List.of(finding("T1", sources)), "thread", "turn"));
        assertTrue(failure.getMessage().contains("连续 2 次"));
        verify(client.prompt(), times(2)).user(anyString());
        verify(events, times(2)).appendLlmResult(eq("thread"), eq("turn"), anyString(), eq("PARSE_FAILED"),
                anyLong(), any(), anyString());
    }

    @Test
    void acceptsASourceShownByAnotherTaskEvenWhenHiddenInTheCurrentTask() throws Exception {
        List<AiSearchService.WebSource> sources = sources();
        var shared = sources.get(4);
        var output = "{\"evaluations\":[" + decision("T1", shared, "ID") + "," + decision("T2", shared, "ID") + "]}";
        when(client.prompt().user(anyString()).call().chatResponse()).thenReturn(of(output));
        clearInvocations(client.prompt());
        var result = evaluator().evaluate(List.of(finding("T1", sources), finding("T2", List.of(shared))), "thread", "turn");
        assertEquals(List.of(shared.evidenceId()), result.get("T1").webEvidenceIdsToUse());
        var sent = ArgumentCaptor.forClass(String.class);
        verify(client.prompt()).user(sent.capture());
        JsonNode tasks = tasks(sent.getValue());
        assertFalse(tasks.get(0).path("webEvidence").toString().contains(shared.evidenceId()));
        assertTrue(tasks.get(1).path("webEvidence").toString().contains(shared.evidenceId()));
    }

    @Test
    void validationUsesTheSameVerifiedFirstSelectionAsThePrompt() throws Exception {
        List<AiSearchService.WebSource> sources = new ArrayList<>(sources().subList(0, 4));
        var verified = AiSearchService.WebSource.verified("official", "https://example.org/verified", "", "",
                "release date confirmed");
        sources.add(verified);
        when(client.prompt().user(anyString()).call().chatResponse()).thenReturn(of(output("T1", verified, "ID")));
        clearInvocations(client.prompt());
        var result = evaluator().evaluate(List.of(finding("T1", sources)), "thread", "turn");
        assertEquals(List.of(verified.evidenceId()), result.get("T1").webEvidenceIdsToUse());
        var sent = ArgumentCaptor.forClass(String.class);
        verify(client.prompt()).user(sent.capture());
        JsonNode provided = tasks(sent.getValue()).get(0).path("webEvidence");
        assertEquals(verified.evidenceId(), provided.get(0).path("evidenceId").asText());
        assertFalse(provided.toString().contains(sources.get(3).evidenceId()));
    }

    private ResearchTaskEvidenceEvaluator evaluator() { return new ResearchTaskEvidenceEvaluator(builder, mapper, 2, events); }

    private List<AiSearchService.WebSource> sources() {
        List<AiSearchService.WebSource> sources = new ArrayList<>();
        for (int i = 0; i < 5; i++) sources.add(new AiSearchService.WebSource("official " + i,
                "https://example.org/source-" + i, "fragment-" + i, "2026-10-08"));
        return sources;
    }

    private ResearchTaskScheduler.ResearchFinding finding(String id, List<AiSearchService.WebSource> sources) {
        return new ResearchTaskScheduler.ResearchFinding(id, "release date", "WEB", List.of(), "confirm date",
                "SUCCEEDED", "PRESENT", "", List.of(), "", sources, "", 0, 1, 0);
    }

    private String decision(String taskId, AiSearchService.WebSource source, String choice) throws Exception {
        return mapper.writeValueAsString(Map.of("taskId", taskId, "status", "ID".equals(choice) ? "SUPPORTED" : "INSUFFICIENT",
                "reason", "check source", "followUpQuery", "",
                "sourceUrlsToCheck", "URL".equals(choice) ? List.of(source.url()) : List.of(),
                "webEvidenceIdsToUse", "ID".equals(choice) ? List.of(source.evidenceId()) : List.of()));
    }

    private String output(String taskId, AiSearchService.WebSource source, String choice) throws Exception {
        return "{\"evaluations\":[" + decision(taskId, source, choice) + "]}";
    }

    private JsonNode tasks(String prompt) throws Exception {
        String normalized = prompt.replace("\r\n", "\n");
        int start = normalized.indexOf('[', normalized.indexOf("# 待验收任务及证据"));
        int end = normalized.indexOf("\n\nsourceUrlsToCheck", start);
        return mapper.readTree(normalized.substring(start, end));
    }
}
