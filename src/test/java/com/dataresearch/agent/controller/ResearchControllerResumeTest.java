package com.dataresearch.agent.controller;

import com.alibaba.cloud.ai.graph.CompiledGraph;
import com.alibaba.cloud.ai.graph.CompileConfig;
import com.alibaba.cloud.ai.graph.KeyStrategy;
import com.alibaba.cloud.ai.graph.StateGraph;
import com.alibaba.cloud.ai.graph.checkpoint.config.SaverConfig;
import com.alibaba.cloud.ai.graph.checkpoint.savers.MemorySaver;
import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.context.WorkingContext;
import com.dataresearch.agent.service.ResearchRunGuard;
import com.dataresearch.agent.service.ResearchTaskProgressStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static com.alibaba.cloud.ai.graph.StateGraph.START;
import static com.alibaba.cloud.ai.graph.StateGraph.END;
import static com.alibaba.cloud.ai.graph.action.AsyncNodeAction.node_async;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ResearchControllerResumeTest {
    private ResearchController controller;
    private CompiledGraph graph;
    private ConversationEventStore events;
    private ResearchRunGuard guard;
    private final List<ConversationEventStore.StoredEvent> users = new ArrayList<>();
    private final AtomicBoolean stop = new AtomicBoolean(true);
    private final AtomicInteger entryCalls = new AtomicInteger();
    private final AtomicInteger finishCalls = new AtomicInteger();

    @BeforeEach
    void setUp() throws Exception {
        events = mock(ConversationEventStore.class);
        guard = mock(ResearchRunGuard.class);
        when(guard.tryAcquire(anyString())).thenAnswer(invocation -> Optional.of(mock(ResearchRunGuard.Lease.class)));
        ObjectMapper mapper = new ObjectMapper();
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        when(builder.build()).thenReturn(mock(ChatClient.class));
        WorkingContext context = new WorkingContext(builder, events, 5000, 4000, 500, 500, 2);
        when(events.appendUser(anyString(), anyString(), anyString())).thenAnswer(invocation -> {
            long id = users.size() + 1;
            users.add(new ConversationEventStore.StoredEvent(id, invocation.getArgument(1),
                    ConversationEventStore.EventType.USER_MESSAGE, null,
                    mapper.valueToTree(Map.of("text", invocation.getArgument(2)))));
            return id;
        });
        when(events.latestUser(anyString(), anyString())).thenAnswer(invocation -> {
            String thread = invocation.getArgument(0);
            String turn = invocation.getArgument(1);
            if (!thread.equals("thread")) return Optional.empty();
            for (int i = users.size() - 1; i >= 0; i--) {
                if (turn.isEmpty() || turn.equals(users.get(i).turnId())) return Optional.of(users.get(i));
            }
            return Optional.empty();
        });
        graph = new StateGraph(KeyStrategy.builder().defaultStrategy(KeyStrategy.REPLACE).build())
                .addNode("plan", node_async(state -> {
                    context.prepare("thread", state.value("turn_id", ""),
                            ((Number) state.value("current_user_event_id", 0)).longValue(), "plan rules", "plan input");
                    entryCalls.incrementAndGet();
                    return Map.of("research_goal", "original plan", "tool_call_count", 7,
                            "research_repair_attempts", 1, "research_tasks", List.of(Map.of("id", "A")));
                }))
                .addNode("final_answer", node_async(state -> {
                    context.prepare("thread", state.value("turn_id", ""),
                            ((Number) state.value("current_user_event_id", 0)).longValue(), "final rules", "final input");
                    finishCalls.incrementAndGet();
                    if (stop.get()) throw new IllegalStateException("injected interruption");
                    assertEquals("original question", state.value("input", ""));
                    assertEquals("thread", state.value("thread_id", ""));
                    assertEquals("original plan", state.value("research_goal", ""));
                    assertEquals(7, state.value("tool_call_count", 0));
                    assertEquals(1, state.value("research_repair_attempts", 0));
                    return Map.of("answer", "finished answer", "execution_status", "SUCCEEDED");
                }))
                .addEdge(START, "plan").addEdge("plan", "final_answer").addEdge("final_answer", END)
                .compile(CompileConfig.builder().saverConfig(SaverConfig.builder().register(new MemorySaver()).build()).build());
        var store = mock(ResearchTaskProgressStore.class);
        when(store.status(anyString(), anyString())).thenReturn(Map.of("task_progress", List.of(), "tool_call_count", 7));
        controller = new ResearchController(graph, events, guard, store, null, context);
    }

    @Test
    void statusFindsLostAskTurnAndResumeKeepsCompleteOriginalState() throws Exception {
        assertEquals("FAILED", controller.ask("original question", "thread").get("execution_status"));
        String turn = users.get(0).turnId();
        var status = controller.status("thread", "");
        assertEquals(turn, status.get("turn_id"));
        assertEquals(true, status.get("can_resume"));
        assertEquals("final_answer", status.get("next_node"));
        stop.set(false);
        var resumed = controller.resume("thread", turn);
        // 失败的 ask 已释放缓存，resume 必须重新读取一次，再沿用原轮执行。
        verify(events, times(2)).latestCompaction("thread", turn, 1L);
        verify(events, times(2)).history("thread", 0L, 1L);
        assertEquals(turn, resumed.get("turn_id"));
        assertEquals("thread", resumed.get("thread_id"));
        assertEquals("finished answer", resumed.get("answer"));
        assertEquals(1, entryCalls.get());
        assertEquals(2, finishCalls.get());
        assertEquals(1, users.size());
        assertEquals("COMPLETED", controller.status("thread", turn).get("resume_status"));
    }

    @Test
    void completedResumeReturnsSavedAnswerWithoutExecutingAgain() {
        stop.set(false);
        String turn = String.valueOf(controller.ask("original question", "thread").get("turn_id"));
        for (int i = 0; i < 2; i++) assertEquals("finished answer", controller.resume("thread", turn).get("answer"));
        assertEquals(1, entryCalls.get());
        assertEquals(1, finishCalls.get());
        assertEquals(1, users.size());
    }

    @Test
    void lockRejectsBothResumeAndNewAskBeforeCreatingAnyEvent() {
        String turn = String.valueOf(controller.ask("original question", "thread").get("turn_id"));
        when(guard.tryAcquire("thread")).thenReturn(Optional.empty());
        assertEquals("RUNNING", controller.resume("thread", turn).get("resume_status"));
        assertEquals("RUNNING", controller.ask("new question", "thread").get("resume_status"));
        assertEquals(false, controller.status("thread", turn).get("can_resume"));
        assertEquals(1, users.size());
        assertEquals(1, finishCalls.get());
    }

    @Test
    void unfinishedTurnBlocksNewAskAndWrongTurnOrThreadCannotResume() {
        controller.ask("original question", "thread");
        assertEquals("RESUMABLE", controller.ask("new question", "thread").get("resume_status"));
        assertEquals("NOT_FOUND", controller.resume("thread", "wrong turn").get("resume_status"));
        assertEquals("NOT_FOUND", controller.resume("other thread", users.get(0).turnId()).get("resume_status"));
        assertEquals(1, users.size());
        assertEquals(1, entryCalls.get());
    }

    @Test
    void oldUnfinishedCheckpointCannotRollbackANewerTurn() {
        controller.ask("original question", "thread");
        String oldTurn = users.get(0).turnId();
        events.appendUser("thread", "newer", "newer question");
        assertEquals("SUPERSEDED", controller.resume("thread", oldTurn).get("resume_status"));
        assertEquals(false, controller.status("thread", oldTurn).get("can_resume"));
        assertEquals("SUPERSEDED", controller.status("thread", oldTurn).get("resume_status"));
        assertEquals(1, entryCalls.get());
    }

    @Test
    void turnWithNoCheckpointCannotBeResumed() {
        events.appendUser("thread", "no-point", "question");
        assertEquals("NO_CHECKPOINT", controller.status("thread", "no-point").get("resume_status"));
        assertEquals("NO_CHECKPOINT", controller.resume("thread", "no-point").get("resume_status"));
        assertEquals(0, entryCalls.get());
    }

    @Test
    void invalidFinalArchiveIsVisibleInStatusAndResumeDoesNotReexecuteNode() {
        controller.ask("original question", "thread");
        String turn = users.get(0).turnId();
        doThrow(new ConversationEventStore.InvalidFinalAnswer("旧格式，缺少完整结果"))
                .when(events).findFinalAnswer("thread", turn, 1L);

        var status = controller.status("thread", turn);
        assertEquals("UNRECOVERABLE_RESULT", status.get("resume_status"));
        assertEquals(false, status.get("can_resume"));
        assertTrue(status.get("resume_error").toString().contains("旧格式"));
        stop.set(false);
        assertEquals("UNRECOVERABLE_RESULT", controller.resume("thread", turn).get("resume_status"));
        assertEquals(1, finishCalls.get());
    }
}
