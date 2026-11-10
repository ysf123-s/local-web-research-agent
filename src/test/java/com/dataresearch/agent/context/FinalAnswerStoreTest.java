package com.dataresearch.agent.context;

import com.dataresearch.agent.mapper.ConversationEventMapper;
import com.dataresearch.agent.mapper.ConversationEventMapper.EventRow;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class FinalAnswerStoreTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final ConversationEventMapper events = mock(ConversationEventMapper.class);
    private final ConversationEventStore store = new ConversationEventStore(events, mapper);

    static Map<String, Object> result(String answer, String status) {
        return Map.of("answer", answer, "answer_claims", List.of(), "answer_sources", List.of(),
                "answer_unsupported_claims", 0, "answer_invalid_citations", 0, "answer_mismatched_citations", 0,
                "execution_status", status, "execution_error", "PARTIAL".equals(status) ? "upstream failure" : "");
    }

    private ObjectNode payload() {
        return mapper.valueToTree(Map.of("node", "final_answer", "formatVersion", 1, "complete", true,
                "currentUserEventId", 7L, "text", "saved answer", "result", result("saved answer", "PARTIAL")));
    }

    @SuppressWarnings("unchecked")
    private void saved(ObjectNode payload) {
        doReturn(List.of(new EventRow(8, "turn", "ASSISTANT_MESSAGE", null, payload.toString()))).when(events).findAnswers("thread", "turn");
    }

    @Test
    void absentResultIsTheOnlyNormalRegenerationCase() {
        assertTrue(store.findFinalAnswer("thread", "turn", 7).isEmpty());
    }

    @Test
    void restoresCompletePartialResultAndRepeatedSaveReturnsTheOriginal() {
        saved(payload());
        var restored = store.findFinalAnswer("thread", "turn", 7).orElseThrow();
        assertEquals(result("saved answer", "PARTIAL"), restored);
        assertEquals(restored, store.saveFinalAnswer("thread", "turn", 7, result("different answer", "SUCCESS")));
        verify(events, never()).insertFinalAnswer(anyString(), anyString(), anyString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"answer", "answer_claims", "answer_sources", "answer_unsupported_claims",
            "answer_invalid_citations", "answer_mismatched_citations", "execution_status", "execution_error"})
    void rejectsEachMissingOutputFieldEvenWhenCompleteIsTrue(String field) {
        var payload = payload();
        ((ObjectNode) payload.get("result")).remove(field);
        saved(payload);
        assertThrows(IllegalStateException.class, () -> store.findFinalAnswer("thread", "turn", 7));
    }

    @ParameterizedTest
    @ValueSource(strings = {"version", "complete", "eventId", "text", "negativeCounter", "invalidCounterType",
            "invalidStatus", "invalidList", "invalidClaim", "invalidSource", "inconsistentCounter"})
    void rejectsMalformedSnapshots(String error) {
        var payload = payload();
        var result = (ObjectNode) payload.get("result");
        switch (error) {
            case "version" -> payload.put("formatVersion", 2);
            case "complete" -> payload.put("complete", false);
            case "eventId" -> payload.put("currentUserEventId", 6);
            case "text" -> payload.put("text", "different text");
            case "negativeCounter" -> result.put("answer_invalid_citations", -1);
            case "invalidCounterType" -> result.put("answer_invalid_citations", "0");
            case "invalidStatus" -> result.put("execution_status", "RUNNING");
            case "invalidList" -> result.putNull("answer_sources");
            case "invalidClaim" -> result.putArray("answer_claims").addObject().put("text", "claim only");
            case "invalidSource" -> result.putArray("answer_sources").addObject().put("id", "source only");
            case "inconsistentCounter" -> result.put("answer_unsupported_claims", 1);
            default -> throw new AssertionError(error);
        }
        saved(payload);
        assertThrows(IllegalStateException.class, () -> store.findFinalAnswer("thread", "turn", 7));
    }

    @Test
    void rejectsLegacyTextWithoutGuessingMissingCitations() {
        saved(mapper.createObjectNode().put("text", "legacy answer"));
        var error = assertThrows(IllegalStateException.class, () -> store.findFinalAnswer("thread", "turn", 7));
        assertTrue(error.getMessage().contains("旧格式"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void rejectsMultipleHistoricalAnswersWithoutDeletingThem() {
        var event = new EventRow(8, "turn", "ASSISTANT_MESSAGE", null, payload().toString());
        doReturn(List.of(event, event)).when(events).findAnswers("thread", "turn");
        assertTrue(assertThrows(IllegalStateException.class, () -> store.findFinalAnswer("thread", "turn", 7))
                .getMessage().contains("多条"));
    }

    @Test
    void rejectsIncompleteCandidateBeforeExecutingInsert() {
        assertThrows(IllegalStateException.class, () -> store.saveFinalAnswer("thread", "turn", 7, Map.of("answer", "only text")));
        verify(events, never()).insertFinalAnswer(anyString(), anyString(), anyString());
    }
}
