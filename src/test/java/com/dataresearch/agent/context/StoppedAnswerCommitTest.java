package com.dataresearch.agent.context;

import com.dataresearch.agent.mapper.ConversationEventMapper;
import com.dataresearch.agent.service.ResearchStopStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class StoppedAnswerCommitTest {
    @Test
    void stoppedTurnDoesNotCommitNewDirectOrFinalAssistantAnswer() {
        ConversationEventMapper mapper = mock(ConversationEventMapper.class);
        ResearchStopStore stops = mock(ResearchStopStore.class);
        doThrow(new ResearchStopStore.Stopped("thread", "turn"))
                .when(stops).commitAnswer(eq("thread"), eq("turn"), eq(7L), any());
        ConversationEventStore events = new ConversationEventStore(mapper, new ObjectMapper(), stops);

        assertThrows(ResearchStopStore.Stopped.class, () -> events.saveDirectAnswer("thread", "turn", 7,
                new ConversationEventStore.DirectAnswer("DIRECT", "SIMPLE", "answer", "")));
        assertThrows(ResearchStopStore.Stopped.class, () -> events.saveFinalAnswer("thread", "turn", 7,
                FinalAnswerStoreTest.result("answer", "SUCCESS")));
        verify(mapper, never()).insertDirectAnswer(anyString(), anyString(), anyString());
        verify(mapper, never()).insertFinalAnswer(anyString(), anyString(), anyString());
    }
}
