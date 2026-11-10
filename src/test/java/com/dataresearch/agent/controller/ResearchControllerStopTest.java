package com.dataresearch.agent.controller;

import com.alibaba.cloud.ai.graph.CompiledGraph;
import com.alibaba.cloud.ai.graph.CompileConfig;
import com.alibaba.cloud.ai.graph.KeyStrategy;
import com.alibaba.cloud.ai.graph.StateGraph;
import com.alibaba.cloud.ai.graph.checkpoint.config.SaverConfig;
import com.alibaba.cloud.ai.graph.checkpoint.savers.MemorySaver;
import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.service.ResearchRunGuard;
import com.dataresearch.agent.service.ResearchStopStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static com.alibaba.cloud.ai.graph.StateGraph.END;
import static com.alibaba.cloud.ai.graph.StateGraph.START;
import static com.alibaba.cloud.ai.graph.action.AsyncNodeAction.node_async;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class ResearchControllerStopTest {
    private final List<ConversationEventStore.StoredEvent> users = new ArrayList<>();
    private final List<String> stoppedTurns = new ArrayList<>();
    private ConversationEventStore events;
    private ResearchRunGuard runGuard;
    private ResearchStopStore stops;

    @BeforeEach
    void setUp() {
        ObjectMapper mapper = new ObjectMapper();
        events = mock(ConversationEventStore.class);
        when(events.appendUser(anyString(), anyString(), anyString())).thenAnswer(call -> {
            synchronized (users) {
                long id = users.size() + 1;
                users.add(new ConversationEventStore.StoredEvent(id, call.getArgument(1),
                        ConversationEventStore.EventType.USER_MESSAGE, null,
                        mapper.valueToTree(Map.of("text", call.getArgument(2)))));
                return id;
            }
        });
        when(events.latestUser(anyString(), anyString())).thenAnswer(call -> {
            if (!"thread".equals(call.getArgument(0))) return Optional.empty();
            String turn = call.getArgument(1);
            synchronized (users) {
                for (int i = users.size() - 1; i >= 0; i--) {
                    if (turn.isEmpty() || users.get(i).turnId().equals(turn)) return Optional.of(users.get(i));
                }
            }
            return Optional.empty();
        });
        stops = mock(ResearchStopStore.class, CALLS_REAL_METHODS);
        doAnswer(call -> {
            synchronized (stoppedTurns) { stoppedTurns.add(call.getArgument(0) + "/" + call.getArgument(1)); }
            return null;
        }).when(stops).request(anyString(), anyString());
        doAnswer(call -> {
            synchronized (stoppedTurns) { return stoppedTurns.contains(call.getArgument(0) + "/" + call.getArgument(1)); }
        }).when(stops).requested(anyString(), anyString());

        runGuard = mock(ResearchRunGuard.class);
        AtomicBoolean busy = new AtomicBoolean();
        when(runGuard.tryAcquire(anyString())).thenAnswer(call -> {
            if (!busy.compareAndSet(false, true)) return Optional.empty();
            ResearchRunGuard.Lease lease = mock(ResearchRunGuard.Lease.class);
            doAnswer(close -> { busy.set(false); return null; }).when(lease).close();
            return Optional.of(lease);
        });
    }

    @Test
    void stopRunningTurnWaitsForCurrentNodeAndThenAllowsNewQuestion() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch secondEntered = new CountDownLatch(1);
        CountDownLatch releaseSecond = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        CompiledGraph graph = graph(new StateGraph(KeyStrategy.builder().defaultStrategy(KeyStrategy.REPLACE).build())
                .addNode("work", node_async(stops.guard(state -> {
                    int call = calls.incrementAndGet();
                    if (call == 1) {
                        entered.countDown();
                        assertTrue(release.await(5, TimeUnit.SECONDS));
                    }
                    if (call == 2) {
                        secondEntered.countDown();
                        assertTrue(releaseSecond.await(5, TimeUnit.SECONDS));
                    }
                    return Map.of("answer", "answer to " + state.value("input", ""),
                            "execution_status", "SUCCESS");
                })))
                .addEdge(START, "work").addEdge("work", END));
        ResearchController controller = controller(graph);

        CompletableFuture<Map<String, Object>> first = CompletableFuture.supplyAsync(
                () -> controller.ask("first", "thread"));
        assertTrue(entered.await(5, TimeUnit.SECONDS));
        String oldTurn = events.latestUser("thread", "").orElseThrow().turnId();
        assertEquals("STOPPING", controller.stop("thread", oldTurn).get("resume_status"));
        assertEquals("STOPPING", controller.status("thread", oldTurn).get("resume_status"));
        assertEquals("STOPPING", controller.ask("too early", "thread").get("resume_status"));
        assertEquals("STOPPING", controller.resume("thread", oldTurn).get("resume_status"));
        assertEquals(1, users.size());

        release.countDown();
        assertEquals("STOPPED", first.get(5, TimeUnit.SECONDS).get("execution_status"));
        assertEquals("STOPPED", controller.status("thread", oldTurn).get("resume_status"));
        assertEquals(false, controller.status("thread", oldTurn).get("can_resume"));
        assertEquals("STOPPED", controller.stop("thread", oldTurn).get("resume_status"));
        assertEquals("STOPPED", controller.resume("thread", oldTurn).get("resume_status"));

        CompletableFuture<Map<String, Object>> secondCall = CompletableFuture.supplyAsync(
                () -> controller.ask("second", "thread"));
        assertTrue(secondEntered.await(5, TimeUnit.SECONDS));
        assertEquals("STOPPED", controller.status("thread", oldTurn).get("resume_status"));
        assertEquals("STOPPED", controller.resume("thread", oldTurn).get("resume_status"));
        assertEquals("STOPPED", controller.stop("thread", oldTurn).get("resume_status"));
        releaseSecond.countDown();
        Map<String, Object> second = secondCall.get(5, TimeUnit.SECONDS);
        assertEquals("SUCCESS", second.get("execution_status"));
        assertEquals("answer to second", second.get("answer"));
        assertNotEquals(oldTurn, second.get("turn_id"));
        assertEquals(2, users.size());
        assertEquals(2, calls.get());
        assertEquals("STOPPED", controller.resume("thread", oldTurn).get("resume_status"));
    }

    @Test
    void stopAbandonsUnfinishedCheckpointWithoutResumingIt() throws Exception {
        AtomicInteger plans = new AtomicInteger();
        AtomicInteger finishes = new AtomicInteger();
        CompiledGraph graph = graph(new StateGraph(KeyStrategy.builder().defaultStrategy(KeyStrategy.REPLACE).build())
                .addNode("plan", node_async(stops.guard(state -> {
                    plans.incrementAndGet();
                    return Map.of("research_goal", "goal for " + state.value("input", ""));
                })))
                .addNode("finish", node_async(stops.guard(state -> {
                    if (finishes.incrementAndGet() == 1) throw new IllegalStateException("injected failure");
                    return Map.of("answer", "answer to " + state.value("input", ""),
                            "execution_status", "SUCCESS");
                })))
                .addEdge(START, "plan").addEdge("plan", "finish").addEdge("finish", END));
        ResearchController controller = controller(graph);

        String oldTurn = String.valueOf(controller.ask("first", "thread").get("turn_id"));
        assertEquals("RESUMABLE", controller.status("thread", oldTurn).get("resume_status"));
        assertEquals("STOPPED", controller.stop("thread", oldTurn).get("resume_status"));
        assertEquals("STOPPED", controller.resume("thread", oldTurn).get("resume_status"));
        assertEquals("answer to second", controller.ask("second", "thread").get("answer"));
        assertEquals(2, plans.get());
        assertEquals(2, finishes.get());
        assertEquals("STOPPED", controller.status("thread", oldTurn).get("resume_status"));
    }

    @Test
    void completedAndUnknownTurnsAreNotMarkedStopped() throws Exception {
        CompiledGraph graph = graph(new StateGraph(KeyStrategy.builder().defaultStrategy(KeyStrategy.REPLACE).build())
                .addNode("work", node_async(stops.guard(state -> Map.of("answer", "done",
                        "execution_status", "SUCCESS"))))
                .addEdge(START, "work").addEdge("work", END));
        ResearchController controller = controller(graph);
        String turn = String.valueOf(controller.ask("question", "thread").get("turn_id"));
        assertEquals("COMPLETED", controller.stop("thread", turn).get("resume_status"));
        assertEquals("NOT_FOUND", controller.stop("thread", "unknown").get("resume_status"));
        assertEquals("done", controller.resume("thread", turn).get("answer"));
        verify(stops, never()).request(anyString(), anyString());
    }

    @Test
    void stopCanAbandonTurnThatNeverReachedItsFirstCheckpoint() throws Exception {
        CompiledGraph graph = graph(new StateGraph(KeyStrategy.builder().defaultStrategy(KeyStrategy.REPLACE).build())
                .addNode("work", node_async(stops.guard(state -> Map.of("answer", "new answer",
                        "execution_status", "SUCCESS"))))
                .addEdge(START, "work").addEdge("work", END));
        ResearchController controller = controller(graph);
        events.appendUser("thread", "lost-turn", "old question");
        assertEquals("NO_CHECKPOINT", controller.status("thread", "lost-turn").get("resume_status"));
        assertEquals("STOPPED", controller.stop("thread", "lost-turn").get("resume_status"));
        assertEquals("STOPPED", controller.resume("thread", "lost-turn").get("resume_status"));
        assertEquals("new answer", controller.ask("new question", "thread").get("answer"));
        assertEquals(2, users.size());
    }

    private ResearchController controller(CompiledGraph graph) {
        return new ResearchController(graph, events, runGuard, null, stops);
    }

    private CompiledGraph graph(StateGraph graph) throws Exception {
        return graph.compile(CompileConfig.builder()
                .saverConfig(SaverConfig.builder().register(new MemorySaver()).build()).build());
    }
}
