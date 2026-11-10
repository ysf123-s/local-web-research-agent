package com.dataresearch.agent.controller;

import com.alibaba.cloud.ai.graph.CompiledGraph;
import com.alibaba.cloud.ai.graph.NodeOutput;
import com.alibaba.cloud.ai.graph.RunnableConfig;
import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.context.WorkingContext;
import com.dataresearch.agent.service.ResearchStopStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** HTTP 执行结束后不能留下旧轮的上下文，包括异常和停止返回。 */
class ResearchControllerContextTest {
    private final CompiledGraph graph = mock(CompiledGraph.class);
    private final ConversationEventStore events = mock(ConversationEventStore.class);
    private final ResearchStopStore stops = mock(ResearchStopStore.class);
    private final AtomicReference<String> turn = new AtomicReference<>();
    private WorkingContext context;
    private ResearchController controller;

    @BeforeEach
    void setUp() {
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        when(builder.build()).thenReturn(mock(ChatClient.class));
        context = new WorkingContext(builder, events, 5000, 4000, 500, 500, 2);
        controller = new ResearchController(graph, events, null, null, stops, context);
        when(events.appendUser(eq("thread"), anyString(), anyString())).thenAnswer(call -> {
            turn.set(call.getArgument(1));
            return 42L;
        });
        when(events.latestCompaction(anyString(), anyString(), anyLong())).thenReturn(Optional.empty());
        when(events.history(anyString(), anyLong(), anyLong())).thenReturn(List.of());
    }

    @Test
    void successfulAskReusesContextAndReleasesItAfterReturning() throws Exception {
        NodeOutput output = mock(NodeOutput.class, RETURNS_DEEP_STUBS);
        when(output.state().data()).thenReturn(Map.of("answer", "done", "execution_status", "SUCCESS"));
        when(graph.invokeAndGetOutput(anyMap(), any(RunnableConfig.class))).thenAnswer(call -> {
            prepareTwice();
            return Optional.of(output);
        });
        assertEquals("done", controller.ask("question", "thread").get("answer"));
        assertReleased();
    }

    @Test
    void failedAskReleasesContextBeforeReturningFailure() throws Exception {
        when(graph.invokeAndGetOutput(anyMap(), any(RunnableConfig.class))).thenAnswer(call -> {
            prepareTwice();
            throw new IllegalStateException("injected interruption");
        });
        assertEquals("FAILED", controller.ask("question", "thread").get("execution_status"));
        assertReleased();
    }

    @Test
    void stoppedAskReleasesContextBeforeReturningStopped() throws Exception {
        when(stops.requested(eq("thread"), anyString())).thenReturn(true);
        when(graph.invokeAndGetOutput(anyMap(), any(RunnableConfig.class))).thenAnswer(call -> {
            prepareTwice();
            throw new ResearchStopStore.Stopped("thread", turn.get());
        });
        assertEquals("STOPPED", controller.ask("question", "thread").get("execution_status"));
        assertReleased();
    }

    private void prepareTwice() {
        context.prepare("thread", turn.get(), 42, "entry rules", "question");
        context.prepare("thread", turn.get(), 42, "final rules", "new evidence");
    }

    private void assertReleased() {
        verify(events, times(1)).history("thread", 0, 42);
        context.prepare("thread", turn.get(), 42, "rules", "input after request");
        verify(events, times(2)).history("thread", 0, 42);
    }
}
