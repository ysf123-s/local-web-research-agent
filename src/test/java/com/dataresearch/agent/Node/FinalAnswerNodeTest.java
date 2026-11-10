package com.dataresearch.agent.Node;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.context.WorkingContext;
import com.dataresearch.agent.support.BudgetedPrompts;
import com.dataresearch.agent.service.AiSearchService;
import com.dataresearch.agent.service.HybridRetrievalService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.List;
import java.util.Map;

import static com.dataresearch.agent.support.ChatResponses.of;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;

class FinalAnswerNodeTest {

    private final ChatClient.Builder builder = mock(ChatClient.Builder.class);
    private final ChatClient client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
    private final WorkingContext workingContext = mock(WorkingContext.class);
    private final ConversationEventStore events = mock(ConversationEventStore.class);
    private final OverAllState state = mock(OverAllState.class);
    private final AiSearchService.WebSource verified = AiSearchService.WebSource.verified(
            "release notes", "https://example.org/release", "snippet", "",
            "The product release date was September 29, 2026.", "jsoup");

    private FinalAnswerNode node(String modelOutput) {
        when(builder.build()).thenReturn(client);
        when(client.prompt(any(Prompt.class)).call().chatResponse()).thenReturn(of(modelOutput));
        BudgetedPrompts.withoutHistory(workingContext);
        when(state.value("input", "")).thenReturn("发布日期是哪天？");
        when(state.value("route", "")).thenReturn("WEB");
        when(state.value("execution_status", "RUNNING")).thenReturn("RUNNING");
        when(state.value("thread_id", "")).thenReturn("thread");
        when(state.value("turn_id", "")).thenReturn("turn");
        when(state.value("current_user_event_id", "")).thenReturn("7");
        when(state.value("web_evidence", List.of())).thenReturn(List.of(verified));
        when(state.value("retrieval_hits", List.of())).thenReturn(List.of());
        when(events.saveFinalAnswer(anyString(), anyString(), anyLong(), any())).thenAnswer(invocation -> invocation.getArgument(3));
        return new FinalAnswerNode(builder, workingContext, events, new ObjectMapper());
    }

    @Test
    void assemblesAnswerFromCheckedClaimsAndStoresIt() {
        var node = node("""
                {"claims":[
                  {"text":"发布日期是 2026 年 9 月 29 日","evidenceIds":["%s"]},
                  {"text":"发布会在线上举行","evidenceIds":["W-ffffffffffffffff"]}
                ],"unresolved":"发布地点无法确认。"}
                """.formatted(verified.evidenceId()));

        Map<String, Object> updates = node.apply(state);

        String answer = (String) updates.get("answer");
        assertEquals("SUCCESS", updates.get("execution_status"));
        assertTrue(answer.startsWith("发布日期是 2026 年 9 月 29 日 [1]\n发布会在线上举行 〔无证据支持〕"), answer);
        assertTrue(answer.contains("未能确认：发布地点无法确认。"), answer);
        assertTrue(answer.contains("[1] release notes — https://example.org/release"), answer);
        assertEquals(1, updates.get("answer_unsupported_claims"));
        assertEquals(1, updates.get("answer_invalid_citations"));
        assertEquals(1, ((List<?>) updates.get("answer_sources")).size());
        verify(events).saveFinalAnswer("thread", "turn", 7L, updates);
    }

    @Test
    void keepsLocalAndWebPremisesInConversionAndStoresTheSameAnswer() {
        var local = new HybridRetrievalService.RetrievalHit("ops-manual:parent:1:child:0",
                "每个 URL 的正文抓取超时上限是 10 秒。", "ops-manual:parent:1", "网页核查预算",
                "每个 URL 的正文抓取超时上限是 10 秒。", Map.of("sourceId", "ops-manual"), 1.0, List.of("dense"));
        var web = AiSearchService.WebSource.verified("Jsoup Connection", "https://jsoup.org/apidocs/",
                "", "", "timeout(int millis) uses milliseconds. A timeout of zero is infinite.", "jsoup");
        String claim = "C：由于手册上限为 10 秒，而 timeout 参数使用毫秒，因此换算为 10 × 1000 = 10000 毫秒，"
                + "应向 timeout 传入 10000，即 timeout(10000)。";
        var node = node("""
                {"claims":[{"text":"%s","evidenceIds":["%s","%s"]}],"unresolved":""}
                """.formatted(claim, local.id(), web.evidenceId()));
        when(state.value("input", "")).thenReturn("请结合手册和官方参数单位完成超时换算。");
        when(state.value("route", "")).thenReturn("BOTH");
        when(state.value("web_evidence", List.of())).thenReturn(List.of(web));
        when(state.value("retrieval_hits", List.of())).thenReturn(List.of(local));

        Map<String, Object> updates = node.apply(state);

        String answer = (String) updates.get("answer");
        assertTrue(answer.startsWith(claim + " [1][2]"), answer);
        assertFalse(answer.contains("〔无证据支持〕"), answer);
        assertEquals("SUCCESS", updates.get("execution_status"));
        assertEquals(0, updates.get("answer_unsupported_claims"));
        assertEquals(0, updates.get("answer_invalid_citations"));
        assertEquals(1, updates.get("answer_mismatched_citations"));
        assertEquals(2, ((List<?>) updates.get("answer_sources")).size());
        var checked = new ObjectMapper().valueToTree(updates.get("answer_claims")).get(0);
        assertEquals(List.of(local.id(), web.evidenceId()), new ObjectMapper()
                .convertValue(checked.path("evidenceIds"), List.class));
        verify(events).saveFinalAnswer("thread", "turn", 7L, updates);
    }

    @Test
    void preservesPartialStatusAndErrorWhenFinalAnswerExplainsTheFailure() {
        var node = node("""
                {"claims":[],"unresolved":"证据判断模型请求失败，无法完成此次核实。"}
                """);
        when(state.value("execution_status", "RUNNING")).thenReturn("PARTIAL");
        when(state.value("execution_error", "")).thenReturn("证据判断模型连续 2 次未返回有效结果");

        Map<String, Object> updates = node.apply(state);

        assertEquals("PARTIAL", updates.get("execution_status"));
        assertEquals("证据判断模型连续 2 次未返回有效结果", updates.get("execution_error"));
        String answer = (String) updates.get("answer");
        assertTrue(answer.contains("未能确认：证据判断模型请求失败"), answer);
        verify(events).saveFinalAnswer("thread", "turn", 7L, updates);
    }

    @Test
    void failsWhenModelReturnsNothingUsable() {
        var node = node("""
                {"claims":[],"unresolved":""}
                """);

        Map<String, Object> updates = node.apply(state);

        assertEquals("FAILED", updates.get("execution_status"));
        assertEquals("", updates.get("answer"));
        verify(events, never()).appendAssistant(anyString(), anyString(), anyString());
        verify(events, never()).saveFinalAnswer(anyString(), anyString(), anyLong(), any());
    }

    @Test
    void reusesSavedResultWithoutPreparingContextOrCallingModel() {
        var node = node("unused model output");
        Map<String, Object> saved = Map.of("answer", "saved", "execution_status", "PARTIAL", "execution_error", "gap");
        when(events.findFinalAnswer("thread", "turn", 7L)).thenReturn(java.util.Optional.of(saved));
        clearInvocations(client, workingContext);

        assertEquals(saved, node.apply(state));

        verify(client, never()).prompt(any(Prompt.class));
        verify(workingContext, never()).prepareBounded(anyString(), anyString(), anyLong(), anyString(), any());
        verify(events, never()).saveFinalAnswer(anyString(), anyString(), anyLong(), any());
    }

    @Test
    void rejectsUnusableSavedRecordBeforeCallingModel() {
        var node = node("unused model output");
        when(events.findFinalAnswer("thread", "turn", 7L)).thenThrow(new IllegalStateException("旧格式，缺少完整结果"));
        clearInvocations(client, workingContext);

        assertTrue(assertThrows(IllegalStateException.class, () -> node.apply(state)).getMessage().contains("旧格式"));
        verify(client, never()).prompt(any(Prompt.class));
        verify(events, never()).saveFinalAnswer(anyString(), anyString(), anyLong(), any());
    }

    @Test
    void contextSaveFailurePropagatesBeforeTheAnswerModel() {
        var node = node("unused model output");
        doThrow(new IllegalStateException("compaction database unavailable")).when(workingContext)
                .prepareBounded(anyString(), anyString(), anyLong(), anyString(), any());
        clearInvocations(client);
        assertEquals("compaction database unavailable",
                assertThrows(IllegalStateException.class, () -> node.apply(state)).getMessage());
        verify(client, never()).prompt(any(Prompt.class));
        verify(events, never()).saveFinalAnswer(anyString(), anyString(), anyLong(), any());
    }

    @Test
    void propagatesSaveFailureInsteadOfCompletingTheGraphWithAnEmptyAnswer() {
        var node = node("{\"claims\":[],\"unresolved\":\"No reliable evidence.\"}");
        when(events.saveFinalAnswer(eq("thread"), eq("turn"), eq(7L), any()))
                .thenThrow(new IllegalStateException("database unavailable"));

        assertEquals("database unavailable", assertThrows(IllegalStateException.class, () -> node.apply(state)).getMessage());
        verify(events, never()).appendAssistant(anyString(), anyString(), anyString());
    }
}
