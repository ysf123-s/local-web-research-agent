package com.dataresearch.agent.context;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.tokenizer.TokenCountEstimator;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executors;

import static com.dataresearch.agent.support.ChatResponses.of;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 验证运行时复用、轮次隔离和压缩提交边界。 */
class WorkingContextRuntimeTest {
    private final ObjectMapper json = new ObjectMapper();
    private final ConversationEventStore events = mock(ConversationEventStore.class);
    private final ChatClient.Builder builder = mock(ChatClient.Builder.class);
    private final ChatClient compact = mock(ChatClient.class, RETURNS_DEEP_STUBS);

    @BeforeEach
    void setUp() {
        when(builder.build()).thenReturn(compact);
        when(events.latestCompaction(anyString(), anyString(), anyLong())).thenReturn(Optional.empty());
        when(events.history(anyString(), anyLong(), anyLong())).thenReturn(List.of());
    }

    @Test
    void reusesHistoryButKeepsEachNodesRulesAndInputFresh() {
        recentHistory();
        WorkingContext context = normalContext();
        try (var run = context.openRun("thread", "turn", 3)) {
            context.prepare("thread", "turn", 3, "entry rules", "entry input");
            Prompt next = context.prepare("thread", "turn", 3, "final rules", "new tool evidence");
            assertEquals(List.of("final rules", "first question", "first answer", "new tool evidence"),
                    next.getInstructions().stream().map(message -> message.getText()).toList());
        }
        verify(events, times(1)).latestCompaction("thread", "turn", 3);
        verify(events, times(1)).history("thread", 0, 3);
        verifyNoInteractions(compact);
    }

    @Test
    void reusesHistoryTokenEstimatesAndStillCountsNewRulesAndInput() throws Exception {
        recentHistory();
        WorkingContext context = normalContext();
        TokenCountEstimator estimator = mock(TokenCountEstimator.class);
        when(estimator.estimate(anyString())).thenReturn(1);
        var field = ModelInputBudget.class.getDeclaredField("estimator");
        field.setAccessible(true);
        field.set(context.inputBudget(), estimator);
        try (var run = context.openRun("thread", "turn", 3)) {
            context.prepare("thread", "turn", 3, "entry rules", "entry input");
            context.prepare("thread", "turn", 3, "final rules", "final input");
        }
        verify(estimator, times(1)).estimate("first question");
        verify(estimator, times(1)).estimate("first answer");
        verify(estimator).estimate("entry rules");
        verify(estimator).estimate("final rules");
        verify(estimator).estimate("entry input");
        verify(estimator).estimate("final input");
    }

    @Test
    void workerThreadsShareOneInitialization() throws Exception {
        recentHistory();
        WorkingContext context = normalContext();
        var workers = Executors.newFixedThreadPool(2);
        try (var run = context.openRun("thread", "turn", 3)) {
            var first = workers.submit(() -> context.prepare("thread", "turn", 3, "rules", "input-a"));
            var second = workers.submit(() -> context.prepare("thread", "turn", 3, "rules", "input-b"));
            assertEquals("input-a", first.get().getUserMessage().getText());
            assertEquals("input-b", second.get().getUserMessage().getText());
        } finally {
            workers.shutdownNow();
        }
        verify(events, times(1)).latestCompaction("thread", "turn", 3);
        verify(events, times(1)).history("thread", 0, 3);
    }

    @Test
    void differentConversationsAndUserBoundariesDoNotShareHistory() {
        when(events.history("a", 0, 3)).thenReturn(List.of(message(1, "a history")));
        when(events.history("b", 0, 3)).thenReturn(List.of(message(1, "b history")));
        when(events.history("a", 0, 5)).thenReturn(List.of(message(4, "newer history")));
        WorkingContext context = normalContext();
        try (var first = context.openRun("a", "turn", 3);
             var second = context.openRun("b", "turn", 3);
             var newer = context.openRun("a", "turn", 5)) {
            assertEquals("a history", context.prepare("a", "turn", 3, "rules", "input").getInstructions().get(1).getText());
            assertEquals("b history", context.prepare("b", "turn", 3, "rules", "input").getInstructions().get(1).getText());
            assertEquals("newer history", context.prepare("a", "turn", 5, "rules", "input").getInstructions().get(1).getText());
        }
    }

    @Test
    void closingRunMakesResumeReloadAndOldCloseCannotClearNewRun() {
        recentHistory();
        WorkingContext context = normalContext();
        var old = context.openRun("thread", "turn", 3);
        context.prepare("thread", "turn", 3, "rules", "input");
        old.close();
        when(events.history("thread", 0, 3)).thenReturn(List.of(message(1, "changed after recovery")));
        try (var resumed = context.openRun("thread", "turn", 3)) {
            assertEquals("changed after recovery", context.prepare("thread", "turn", 3, "rules", "input")
                    .getInstructions().get(1).getText());
            old.close();
            context.prepare("thread", "turn", 3, "other rules", "other input");
        }
        verify(events, times(2)).history("thread", 0, 3);
    }

    @Test
    void callsOutsideRunContinueReadingFreshHistory() {
        recentHistory();
        WorkingContext context = normalContext();
        context.prepare("thread", "turn", 3, "rules", "input");
        when(events.history("thread", 0, 3)).thenReturn(List.of(message(1, "fresh database history")));
        assertEquals("fresh database history", context.prepare("thread", "turn", 3, "rules", "input")
                .getInstructions().get(1).getText());
        verify(events, times(2)).history("thread", 0, 3);
    }

    @Test
    void successfulCompactionUpdatesMemoryAndIsNotRepeatedAtNextNode() {
        compressionHistory();
        WorkingContext context = compactingContext();
        try (var run = context.openRun("thread", "turn", 5)) {
            context.prepare("thread", "turn", 5, "rules", "new question");
            clearInvocations(compact);
            Prompt finalPrompt = context.prepare("thread", "turn", 5, "final rules", "final input");
            assertTrue(finalPrompt.getContents().contains("compressed history"));
            assertFalse(finalPrompt.getContents().contains("historical details"));
            assertEquals("recent question", finalPrompt.getInstructions().get(2).getText());
            verifyNoInteractions(compact);
        }
        verify(events, times(1)).appendCompaction("thread", "turn", "compressed history", 2);
        verify(events, times(1)).latestCompaction("thread", "turn", 5);
        verify(events, times(1)).history("thread", 0, 5);
    }

    @Test
    void failedModelCompressionKeepsOriginalHistoryForRetry() {
        compressionHistory();
        when(compact.prompt(any(Prompt.class)).call().chatResponse())
                .thenThrow(new IllegalStateException("temporary model failure")).thenReturn(of("compressed history"));
        WorkingContext context = compactingContext();
        try (var run = context.openRun("thread", "turn", 5)) {
            assertThrows(IllegalStateException.class, () -> context.prepare("thread", "turn", 5, "rules", "input"));
            verify(events, never()).appendCompaction(anyString(), anyString(), anyString(), anyLong());
            Prompt retry = context.prepare("thread", "turn", 5, "rules", "input");
            assertTrue(retry.getContents().contains("compressed history"));
        }
        verify(events, times(1)).history("thread", 0, 5);
        verify(events, times(1)).appendCompaction("thread", "turn", "compressed history", 2);
    }

    @Test
    void failedCompactionSaveDoesNotPublishUnsavedMemory() {
        compressionHistory();
        when(events.appendCompaction(anyString(), anyString(), anyString(), anyLong()))
                .thenThrow(new IllegalStateException("temporary database failure")).thenReturn(6L);
        WorkingContext context = compactingContext();
        try (var run = context.openRun("thread", "turn", 5)) {
            assertThrows(IllegalStateException.class, () -> context.prepare("thread", "turn", 5, "rules", "input"));
            clearInvocations(compact);
            Prompt retry = context.prepare("thread", "turn", 5, "rules", "input");
            assertTrue(retry.getContents().contains("compressed history"));
            verify(compact, atLeastOnce()).prompt(any(Prompt.class));
        }
        verify(events, times(2)).appendCompaction("thread", "turn", "compressed history", 2);
    }

    @Test
    void changedNodeRulesStillEnforceBudgetAndDoNotReplaceHistoryOnFailure() {
        recentHistory();
        when(compact.prompt(any(Prompt.class)).call().chatResponse()).thenReturn(of("short summary"));
        WorkingContext context = new WorkingContext(builder, events, 1000, 1000, 0, 850, 2);
        try (var run = context.openRun("thread", "turn", 3)) {
            context.prepare("thread", "turn", 3, "rules", "input");
            var failure = assertThrows(IllegalStateException.class, () -> context.prepare("thread", "turn", 3,
                    "very long rule ".repeat(900), "input"));
            assertTrue(failure.getMessage().contains("超过模型输入预算"));
            assertEquals("first question", context.prepare("thread", "turn", 3, "rules", "input")
                    .getInstructions().get(1).getText());
        }
        verify(events, never()).appendCompaction(anyString(), anyString(), anyString(), anyLong());
        verify(events, times(1)).history("thread", 0, 3);
    }

    private WorkingContext normalContext() {
        return new WorkingContext(builder, events, 5000, 4000, 500, 500, 2);
    }

    private WorkingContext compactingContext() {
        return new WorkingContext(builder, events, 1500, 1300, 300, 300, 1);
    }

    private void recentHistory() {
        when(events.history("thread", 0, 3)).thenReturn(List.of(message(1, "first question"), message(2, "first answer")));
    }

    private void compressionHistory() {
        when(events.history("thread", 0, 5)).thenReturn(List.of(message(1, "historical details ".repeat(700)),
                message(2, "old answer"), message(3, "recent question"), message(4, "recent answer")));
        when(compact.prompt(any(Prompt.class)).call().chatResponse()).thenReturn(of("compressed history"));
    }

    private ConversationEventStore.StoredEvent message(long id, String text) {
        return new ConversationEventStore.StoredEvent(id, "old-turn",
                id % 2 == 1 ? ConversationEventStore.EventType.USER_MESSAGE : ConversationEventStore.EventType.ASSISTANT_MESSAGE,
                null, json.createObjectNode().put("text", text));
    }
}
