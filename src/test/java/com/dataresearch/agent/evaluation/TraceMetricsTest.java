package com.dataresearch.agent.evaluation;

import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.context.ConversationEventStore.EventType;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TraceMetricsTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private long id;

    @Test
    void countsToolsSkillsModelCallsAndReportedTokens() {
        Map<String, Object> missingUsage = new HashMap<>();
        missingUsage.put("outcome", "OK");
        missingUsage.put("durationMillis", 300);
        missingUsage.put("promptTokens", null);
        List<ConversationEventStore.TurnEvent> events = List.of(
                event(EventType.USER_MESSAGE, Map.of("text", "问题")),
                event(EventType.LLM_CALL, Map.of("stage", "EntryNode", "attempt", 1)),
                event(EventType.LLM_RESULT, Map.of("outcome", "OK", "durationMillis", 1200,
                        "promptTokens", 4500, "completionTokens", 80)),
                event(EventType.TOOL_CALL, Map.of("toolName", "read_skill", "arguments", Map.of("name", "version-check"))),
                event(EventType.TOOL_RESULT, Map.of("success", true)),
                event(EventType.TOOL_CALL, Map.of("toolName", "search_web", "arguments", Map.of("query", "pgvector"))),
                event(EventType.TOOL_RESULT, Map.of("success", false)),
                event(EventType.LLM_CALL, Map.of("stage", "ResearchTaskEvidenceEvaluator", "attempt", 2)),
                event(EventType.LLM_RESULT, Map.of("outcome", "PARSE_FAILED", "durationMillis", 800,
                        "promptTokens", 3000, "completionTokens", 20)),
                event(EventType.LLM_CALL, Map.of("stage", "FinalAnswerNode", "attempt", 1)),
                event(EventType.LLM_RESULT, missingUsage));

        TraceMetrics metrics = TraceMetrics.from(events);

        assertEquals(2, metrics.toolCalls());
        assertEquals(1, metrics.toolFailures());
        assertEquals(Map.of("read_skill", 1, "search_web", 1), metrics.toolsByName());
        assertEquals(List.of("version-check"), metrics.skillsRead());
        assertEquals(3, metrics.llmCalls());
        assertEquals(1, metrics.llmFailures());
        assertEquals(1, metrics.llmRetries());
        assertEquals(2, metrics.llmUsageReported());
        assertEquals(7500, metrics.promptTokens());
        assertEquals(100, metrics.completionTokens());
        assertEquals(2300, metrics.llmMillis());
        assertEquals(1, metrics.llmByStage().get("FinalAnswerNode"));
    }

    @Test
    void noEventsGiveEmptyMetrics() {
        assertEquals(TraceMetrics.EMPTY, TraceMetrics.from(List.of()));
        assertEquals(TraceMetrics.EMPTY, TraceMetrics.from(null));
    }

    private ConversationEventStore.TurnEvent event(EventType type, Map<String, Object> payload) {
        return new ConversationEventStore.TurnEvent(++id, type, "call-" + id, mapper.valueToTree(payload),
                OffsetDateTime.now());
    }
}
