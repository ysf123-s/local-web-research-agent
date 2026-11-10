package com.dataresearch.agent.Node;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.context.ModelInputBudget;
import com.dataresearch.agent.context.WorkingContext;
import com.dataresearch.agent.service.AiSearchService;
import com.dataresearch.agent.service.AnswerCitations;
import com.dataresearch.agent.support.ChatResponses;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.LongFunction;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 真实输入整理、最终回答和引用组装；模型与事件存储受控，不能作为真实生成质量通过。 */
class FinalAnswerExcerptGuardTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final ChatClient.Builder builder = mock(ChatClient.Builder.class);
    private final ChatClient client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
    private final ConversationEventStore events = mock(ConversationEventStore.class);
    private final WorkingContext context = mock(WorkingContext.class);
    private final List<Prompt> sent = new ArrayList<>();
    private static final String QUESTION = "Does NovaCache support shared-cache operation across processes?";
    private static final String FACT = "NovaCache supports shared-cache operation for reusing cached results.";
    private static final String SCOPE = "This feature is limited to one process. Cross-process sharing is not supported.";

    @ParameterizedTest
    @ValueSource(longs = {450, 10000})
    void finalGenerationReceivesTheSameScopeUnderWideAndSmallBudgets(long allowance) throws Exception {
        var source = source(longBody(SCOPE));
        prepare(allowance);
        when(client.prompt(any(Prompt.class)).call().chatResponse()).thenAnswer(invocation -> {
            // 模拟模型按实际收到的资料作答；旧实现缺失限制时会产生错误的宽泛回答。
            boolean hasScope = sent.get(sent.size() - 1).getContents().contains(SCOPE);
            return ChatResponses.of(output(List.of(new AnswerCitations.Claim(hasScope
                    ? "Shared caching is limited to one process; cross-process sharing is not supported."
                    : "Shared caching is supported across processes.", List.of(source.evidenceId())))));
        });
        var state = state(List.of(source));
        String before = mapper.writeValueAsString(state.data());
        var result = new FinalAnswerNode(builder, context, events, mapper).apply(state);
        assertTrue(sent.get(0).getContents().contains(FACT));
        assertTrue(sent.get(0).getContents().contains(SCOPE));
        assertTrue(((String) result.get("answer")).contains("cross-process sharing is not supported"));
        assertEquals(0, result.get("answer_invalid_citations"));
        assertEquals(1, ((List<?>) result.get("answer_sources")).size());
        assertEquals(before, mapper.writeValueAsString(state.data()));
        verify(events).saveFinalAnswer("excerpt-test", "turn", 1L, result);
    }

    @Test
    void modelCannotPublishAClaimBasedOnlyOnABodyWithheldByBudget() throws Exception {
        var source = source(longBody(oversizedScope()));
        prepare(450);
        when(client.prompt(any(Prompt.class)).call().chatResponse()).thenReturn(ChatResponses.of(output(
                List.of(new AnswerCitations.Claim("Shared caching is supported across processes.", List.of(source.evidenceId()))))));
        var result = new FinalAnswerNode(builder, context, events, mapper).apply(state(List.of(source)));
        assertFalse(((String) result.get("answer")).contains("Shared caching is supported across processes."));
        assertTrue(((String) result.get("answer")).contains("未能确认"));
        assertTrue(((List<?>) result.get("answer_claims")).isEmpty());
        assertTrue(((List<?>) result.get("answer_sources")).isEmpty());
        assertFalse(sent.get(0).getContents().contains(FACT));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void retainsOtherReadableFactsButWithholdsACombinedClaimUsingHiddenBody(boolean alternateCase) throws Exception {
        var blocked = source(longBody(oversizedScope()));
        var readable = new AiSearchService.WebSource("Supported OS", "https://example.org/os", "NovaCache runs on Linux.", "");
        prepare(700);
        String blockedId = alternateCase ? " " + blocked.evidenceId().toLowerCase(java.util.Locale.ROOT) + " " : blocked.evidenceId();
        when(client.prompt(any(Prompt.class)).call().chatResponse()).thenReturn(ChatResponses.of(output(List.of(
                new AnswerCitations.Claim("NovaCache runs on Linux.", List.of(readable.evidenceId())),
                new AnswerCitations.Claim("Cross-process sharing works on Linux.",
                        List.of(blockedId, readable.evidenceId()))))));
        var result = new FinalAnswerNode(builder, context, events, mapper).apply(state(List.of(blocked, readable)));
        String answer = (String) result.get("answer");
        assertTrue(answer.contains("NovaCache runs on Linux."));
        assertFalse(answer.contains("Cross-process sharing works on Linux."));
        assertTrue(answer.contains("未能确认"));
        assertEquals(1, ((List<?>) result.get("answer_sources")).size());
    }

    @Test
    void gateCannotTreatTheWithheldBodyAsSufficientEvenIfModelSaysSo() {
        when(builder.build()).thenReturn(client);
        when(client.prompt().user(anyString()).call().chatResponse()).thenReturn(ChatResponses.of("""
                {"status":"SUFFICIENT","reason":"model assumed a usable body","followUpQuery":"",
                 "sourceUrlsToCheck":[],"taskRepairs":[]}
                """));
        var source = source(longBody("This feature is limited to " + "one deployment environment ".repeat(3000) + "."));
        var result = new EvidenceGateNode(builder, mapper, 1, null, events,
                new ModelInputBudget(7000, 7000, 0, 0)).apply(state(List.of(source)));
        assertEquals("INSUFFICIENT", result.get("evidence_status"));
    }

    @Test
    void aWithheldSourceRemovedEntirelyCannotSupportACombinedClaim() throws Exception {
        var blocked = new AiSearchService.WebSource("Fictional manual",
                "https://example.org/" + "identity-path-".repeat(500), longBody(oversizedScope()), "2026-10-08");
        var readable = new AiSearchService.WebSource("Supported OS", "https://example.org/os", "NovaCache runs on Linux.", "");
        prepare(700);
        when(client.prompt(any(Prompt.class)).call().chatResponse()).thenReturn(ChatResponses.of(output(List.of(
                new AnswerCitations.Claim("NovaCache runs on Linux.", List.of(readable.evidenceId())),
                new AnswerCitations.Claim("Cross-process sharing works on Linux.",
                        List.of(blocked.evidenceId(), readable.evidenceId()))))));
        var result = new FinalAnswerNode(builder, context, events, mapper).apply(state(List.of(readable, blocked)));
        assertFalse(sent.get(0).getContents().contains(blocked.url()));
        String answer = (String) result.get("answer");
        assertTrue(answer.contains("NovaCache runs on Linux."));
        assertFalse(answer.contains("Cross-process sharing works on Linux."));
        assertTrue(answer.contains("未能确认"));
        assertEquals(1, ((List<?>) result.get("answer_sources")).size());
    }

    @SuppressWarnings("unchecked")
    private void prepare(long allowance) {
        when(builder.build()).thenReturn(client);
        when(context.inputBudget()).thenReturn(ModelInputBudget.standalone());
        when(context.prepareBounded(anyString(), anyString(), anyLong(), anyString(), any())).thenAnswer(invocation -> {
            LongFunction<String> input = invocation.getArgument(4);
            String user = input.apply(allowance);
            assertTrue(ModelInputBudget.standalone().userTokens(user) <= allowance);
            Prompt prompt = new Prompt(List.of(new SystemMessage(invocation.getArgument(3, String.class)), new UserMessage(user)));
            sent.add(prompt);
            return prompt;
        });
        when(events.saveFinalAnswer(anyString(), anyString(), anyLong(), any())).thenAnswer(invocation -> invocation.getArgument(3));
    }

    private String output(List<AnswerCitations.Claim> claims) throws Exception {
        return mapper.writeValueAsString(Map.of("claims", claims, "unresolved", ""));
    }

    private OverAllState state(List<AiSearchService.WebSource> sources) {
        return new OverAllState(Map.of("input", QUESTION, "route", "WEB", "web_evidence", sources,
                "thread_id", "excerpt-test", "turn_id", "turn", "current_user_event_id", 1L));
    }

    private AiSearchService.WebSource source(String body) {
        return new AiSearchService.WebSource("Fictional manual", "https://example.org/novacache", body, "2026-10-08");
    }

    private String oversizedScope() {
        return "This feature is limited to " + "one named deployment environment ".repeat(120)
                + "; cross-process sharing is not supported.";
    }

    private String longBody(String scope) {
        return FACT + "\n" + "Installation and architecture background information. ".repeat(300) + "\n" + scope;
    }
}
