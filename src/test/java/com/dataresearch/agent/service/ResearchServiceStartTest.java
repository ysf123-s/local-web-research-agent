package com.dataresearch.agent.service;

import com.alibaba.cloud.ai.graph.CompileConfig;
import com.alibaba.cloud.ai.graph.CompiledGraph;
import com.alibaba.cloud.ai.graph.KeyStrategy;
import com.alibaba.cloud.ai.graph.StateGraph;
import com.alibaba.cloud.ai.graph.checkpoint.config.SaverConfig;
import com.alibaba.cloud.ai.graph.checkpoint.savers.MemorySaver;
import com.dataresearch.agent.context.ConversationEventStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static com.alibaba.cloud.ai.graph.StateGraph.END;
import static com.alibaba.cloud.ai.graph.StateGraph.START;
import static com.alibaba.cloud.ai.graph.action.AsyncNodeAction.node_async;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 后台启动：立即返回轮次、执行期间持有会话锁、结束后释放，并限制同时运行的后台研究数。 */
class ResearchServiceStartTest {

    private final List<ConversationEventStore.StoredEvent> users = new ArrayList<>();
    private final Set<String> locked = ConcurrentHashMap.newKeySet();
    private final ObjectMapper mapper = new ObjectMapper();
    private ConversationEventStore events;
    private ResearchRunGuard guard;
    private final CountDownLatch entered = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);

    @BeforeEach
    void setUp() {
        events = mock(ConversationEventStore.class);
        when(events.appendUser(anyString(), anyString(), anyString())).thenAnswer(call -> {
            synchronized (users) {
                long id = users.size() + 1;
                users.add(new ConversationEventStore.StoredEvent(id, call.getArgument(1),
                        ConversationEventStore.EventType.USER_MESSAGE, call.getArgument(0),
                        mapper.valueToTree(Map.of("text", call.getArgument(2)))));
                return id;
            }
        });
        // callId 字段在这里借来保存 threadId，便于按会话查找。
        when(events.latestUser(anyString(), anyString())).thenAnswer(call -> {
            String thread = call.getArgument(0);
            String turn = call.getArgument(1);
            synchronized (users) {
                for (int i = users.size() - 1; i >= 0; i--) {
                    var user = users.get(i);
                    if (user.callId().equals(thread) && (turn.isEmpty() || user.turnId().equals(turn))) {
                        return Optional.of(user);
                    }
                }
            }
            return Optional.empty();
        });
        guard = mock(ResearchRunGuard.class);
        when(guard.tryAcquire(anyString())).thenAnswer(call -> {
            String thread = call.getArgument(0);
            if (!locked.add(thread)) return Optional.empty();
            ResearchRunGuard.Lease lease = mock(ResearchRunGuard.Lease.class);
            doAnswer(close -> { locked.remove(thread); return null; }).when(lease).close();
            return Optional.of(lease);
        });
    }

    @Test
    void returnsTheTurnImmediatelyAndHoldsTheSessionLockUntilTheRunEnds() throws Exception {
        ResearchService service = service(2);

        Map<String, Object> started = service.start("question", "thread");

        assertEquals("RUNNING", started.get("resume_status"));
        String turn = (String) started.get("turn_id");
        assertFalse(turn.isBlank());
        assertTrue(entered.await(5, TimeUnit.SECONDS));
        assertEquals("RUNNING", service.status("thread", turn).get("resume_status"));
        assertEquals("RUNNING", service.start("again", "thread").get("resume_status"));
        assertEquals("RUNNING", service.ask("again", "thread").get("resume_status"));
        assertEquals(1, users.size(), "a busy session does not record another question");

        release.countDown();
        Map<String, Object> done = awaitStatus(service, "thread", turn, "COMPLETED");
        assertEquals("answer to question", ((Map<?, ?>) done.get("result")).get("answer"));
        assertFalse(locked.contains("thread"), "the background run releases the session lock");
    }

    @Test
    void limitsConcurrentBackgroundRunsWithoutRecordingRejectedQuestions() throws Exception {
        ResearchService service = service(1);
        String first = (String) service.start("question", "thread-a").get("turn_id");
        assertTrue(entered.await(5, TimeUnit.SECONDS));

        Map<String, Object> rejected = service.start("question", "thread-b");

        assertEquals("BUSY", rejected.get("resume_status"));
        assertEquals(1, users.size());
        assertFalse(locked.contains("thread-b"));
        release.countDown();
        awaitStatus(service, "thread-a", first, "COMPLETED");
        awaitSlot(service, "thread-b");
    }

    @Test
    void backgroundStartNeedsTheDatabaseLock() throws Exception {
        ResearchService service = new ResearchService(graph(), events, null, null, null, null, 1);
        assertThrows(IllegalStateException.class, () -> service.start("question", "thread"));
    }

    private ResearchService service(int maxBackgroundRuns) throws Exception {
        return new ResearchService(graph(), events, guard, null, null, null, maxBackgroundRuns);
    }

    private CompiledGraph graph() throws Exception {
        return new StateGraph(KeyStrategy.builder().defaultStrategy(KeyStrategy.REPLACE).build())
                .addNode("work", node_async(state -> {
                    entered.countDown();
                    assertTrue(release.await(5, TimeUnit.SECONDS));
                    return Map.of("answer", "answer to " + state.value("input", ""), "execution_status", "SUCCESS");
                }))
                .addEdge(START, "work").addEdge("work", END)
                .compile(CompileConfig.builder()
                        .saverConfig(SaverConfig.builder().register(new MemorySaver()).build()).build());
    }

    private static Map<String, Object> awaitStatus(ResearchService service, String thread, String turn, String expected)
            throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5000;
        while (true) {
            Map<String, Object> status = service.status(thread, turn);
            if (expected.equals(status.get("resume_status"))) return status;
            if (System.currentTimeMillis() > deadline) throw new AssertionError("status stayed " + status.get("resume_status"));
            Thread.sleep(10);
        }
    }

    private static void awaitSlot(ResearchService service, String thread) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5000;
        while (!"RUNNING".equals(service.start("next", thread).get("resume_status"))
                || service.status(thread, "").get("turn_id").toString().isBlank()) {
            if (System.currentTimeMillis() > deadline) throw new AssertionError("background slot was not released");
            Thread.sleep(10);
        }
    }
}