package com.dataresearch.agent.service;

import com.dataresearch.agent.context.ConversationEventStore.EventType;
import com.dataresearch.agent.context.ConversationEventStore.TurnEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ResearchEventViewTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void toolCallKeepsTheToolNameAndShortArguments() throws Exception {
        var view = view(EventType.TOOL_CALL, """
                {"toolName":"ai_web_search","arguments":{"query":"milvus latest release","taskId":"milvus","mode":"agent","trigger":"model","extra":"x"}}""");

        assertEquals("TOOL_CALL", view.get("type"));
        assertEquals("ai_web_search", view.get("tool"));
        assertEquals("milvus latest release", view.get("query"));
        assertEquals("milvus", view.get("taskId"));
        assertEquals("agent", view.get("mode"));
        assertFalse(view.containsKey("extra"));
        assertEquals("c1", view.get("callId"));
        assertEquals("2026-11-20T10:00Z", view.get("at"));
    }

    @Test
    void searchResultListsAtMostFiveTitlesAndNoPageText() throws Exception {
        StringBuilder sources = new StringBuilder();
        for (int i = 0; i < 7; i++) {
            if (i > 0) sources.append(',');
            sources.append("{\"title\":\"t").append(i).append("\",\"url\":\"https://e.org/").append(i)
                    .append("\",\"snippet\":\"").append("long snippet ".repeat(50)).append("\",\"content\":\"body\"}");
        }
        var view = view(EventType.TOOL_RESULT, "{\"success\":true,\"result\":{\"provider\":\"tavily\",\"sources\":["
                + sources + "],\"fallbackReason\":\"\"}}");

        assertEquals("search", view.get("kind"));
        assertEquals("tavily", view.get("provider"));
        assertEquals(7, view.get("count"));
        assertEquals(5, ((List<?>) view.get("sources")).size());
        assertEquals(Map.of("title", "t0", "url", "https://e.org/0"), ((List<?>) view.get("sources")).get(0));
        String json = JSON.writeValueAsString(view);
        assertFalse(json.contains("snippet") || json.contains("body"), json);
        assertFalse(view.containsKey("fallbackReason"), "blank values are dropped");
    }

    @Test
    void pageResultKeepsStatusAndReaderButNotContent() throws Exception {
        var view = view(EventType.TOOL_RESULT, """
                {"success":false,"result":{"url":"https://milvus.io/docs","title":"Docs","content":"page body","fetchStatus":"FAILED","fetchedBy":"","fetchError":"网页域名解析到非公网地址"}}""");

        assertEquals("page", view.get("kind"));
        assertEquals(false, view.get("success"));
        assertEquals("FAILED", view.get("fetchStatus"));
        assertEquals("网页域名解析到非公网地址", view.get("fetchError"));
        assertFalse(view.containsKey("fetchedBy"));
        assertFalse(JSON.writeValueAsString(view).contains("page body"));
    }

    @Test
    void localSkillAndErrorResultsAreRecognisedByShape() throws Exception {
        var local = view(EventType.TOOL_RESULT, """
                {"success":true,"result":[{"parentTitle":"pgvector notes","text":"x"},{"parentTitle":"pgvector notes"},{"parentTitle":"milvus"}]}""");
        assertEquals("local", local.get("kind"));
        assertEquals(3, local.get("count"));
        assertEquals(List.of("pgvector notes", "milvus"), local.get("titles"));

        var degraded = view(EventType.TOOL_RESULT, """
                {"success":true,"result":{"hits":[{"parentTitle":"a"}],"channelErrors":{"keyword":"timeout"}}}""");
        assertEquals("local", degraded.get("kind"));
        assertEquals("{\"keyword\":\"timeout\"}", degraded.get("channelErrors"));

        var skill = view(EventType.TOOL_RESULT, "{\"success\":true,\"result\":{\"name\":\"version-check\",\"chars\":420}}");
        assertEquals("skill", skill.get("kind"));
        assertEquals(420, skill.get("chars"));

        var error = view(EventType.TOOL_RESULT, "{\"success\":false,\"result\":{\"error\":\"工具调用额度已用完\"}}");
        assertEquals("error", error.get("kind"));
        assertEquals("工具调用额度已用完", error.get("error"));
    }

    @Test
    void modelCallsKeepStageDurationAndTokensAndTruncateLongErrors() throws Exception {
        var call = view(EventType.LLM_CALL, "{\"stage\":\"ResearchPlanNode\",\"attempt\":2}");
        assertEquals("ResearchPlanNode", call.get("stage"));
        assertEquals(2, call.get("attempt"));

        var result = view(EventType.LLM_RESULT, "{\"outcome\":\"CALL_FAILED\",\"durationMillis\":21500,\"promptTokens\":4300,"
                + "\"completionTokens\":120,\"error\":\"" + "x".repeat(500) + "\"}");
        assertEquals("CALL_FAILED", result.get("outcome"));
        assertEquals(21500L, result.get("durationMillis"));
        assertEquals(4300, result.get("promptTokens"));
        String error = (String) result.get("error");
        assertEquals(ResearchEventView.MAX_TEXT + 1, error.length());
        assertTrue(error.endsWith("…"));
    }

    @Test
    void answerEventCarriesOnlyTheNodeName() throws Exception {
        var view = view(EventType.ASSISTANT_MESSAGE, "{\"node\":\"final_answer\",\"text\":\"full answer\"}");

        assertEquals("final_answer", view.get("node"));
        assertFalse(JSON.writeValueAsString(view).contains("full answer"));
    }

    private static Map<String, Object> view(EventType type, String payload) throws Exception {
        return ResearchEventView.of(new TurnEvent(7, type, "c1", JSON.readTree(payload),
                java.time.OffsetDateTime.parse("2026-11-20T10:00:00Z")));
    }
}