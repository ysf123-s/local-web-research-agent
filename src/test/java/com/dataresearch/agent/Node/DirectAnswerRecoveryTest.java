package com.dataresearch.agent.Node;

import com.alibaba.cloud.ai.graph.CompileConfig;
import com.alibaba.cloud.ai.graph.KeyStrategy;
import com.alibaba.cloud.ai.graph.StateGraph;
import com.alibaba.cloud.ai.graph.checkpoint.config.SaverConfig;
import com.alibaba.cloud.ai.graph.checkpoint.savers.MemorySaver;
import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.context.WorkingContext;
import com.dataresearch.agent.controller.ResearchController;
import com.dataresearch.agent.service.ResearchRunGuard;
import com.dataresearch.agent.support.ChatResponses;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static com.alibaba.cloud.ai.graph.StateGraph.END;
import static com.alibaba.cloud.ai.graph.StateGraph.START;
import static com.alibaba.cloud.ai.graph.action.AsyncEdgeAction.edge_async;
import static com.alibaba.cloud.ai.graph.action.AsyncNodeAction.node_async;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 通过受控持久化，让真实入口节点和控制器从图保存点恢复执行。 */
class DirectAnswerRecoveryTest {
    private static final class SimulatedCrash extends Error { }

    @Test
    void committedDirectAnswerSurvivesInterruptedCheckpointWithoutAnotherModelCall() throws Exception {
        var fixture = new Fixture();
        fixture.crashAfterSave.set(true);
        var first = fixture.controller();
        fixture.interruptedAsk(first);
        String turn = fixture.users.get(0).turnId();
        assertEquals("entry", first.status("thread", turn).get("next_node"));
        assertEquals(1, fixture.savedRows.get());
        assertEquals(1, fixture.modelCalls.get());

        var resumed = fixture.controller().resume("thread", turn);

        assertEquals("DIRECT", resumed.get("route"));
        assertEquals("SIMPLE", resumed.get("research_mode"));
        assertEquals("Hello.", resumed.get("answer"));
        assertEquals(List.of(), resumed.get("answer_claims"));
        assertEquals(List.of(), resumed.get("answer_sources"));
        assertEquals(0, resumed.get("answer_invalid_citations"));
        assertEquals("SUCCESS", resumed.get("execution_status"));
        assertEquals(turn, resumed.get("turn_id"));
        assertEquals(1, fixture.users.size());
        assertEquals(1, fixture.savedRows.get());
        assertEquals(1, fixture.modelCalls.get());
        assertEquals("COMPLETED", fixture.controller().status("thread", turn).get("resume_status"));
    }

    @Test
    void interruptionBeforeSavingDirectResultCanRegenerateIt() throws Exception {
        var fixture = new Fixture();
        fixture.crashBeforeResult.set(true);
        fixture.interruptedAsk(fixture.controller());
        assertEquals(0, fixture.savedRows.get());

        var resumed = fixture.controller().resume("thread", fixture.users.get(0).turnId());

        assertEquals("SUCCESS", resumed.get("execution_status"));
        assertEquals(2, fixture.modelCalls.get());
        assertEquals(1, fixture.savedRows.get());
    }

    @Test
    void failedSaveLeavesEntryCheckpointResumable() throws Exception {
        var fixture = new Fixture();
        fixture.failSave.set(true);
        var controller = fixture.controller();
        assertEquals("FAILED", controller.ask("Say hello.", "thread").get("execution_status"));
        String turn = fixture.users.get(0).turnId();
        assertEquals("entry", controller.status("thread", turn).get("next_node"));
        assertEquals(true, controller.status("thread", turn).get("can_resume"));
        assertEquals(0, fixture.savedRows.get());

        fixture.failSave.set(false);
        assertEquals("Hello.", fixture.controller().resume("thread", turn).get("answer"));
        assertEquals(1, fixture.savedRows.get());
    }

    @Test
    void invalidStoredDirectResultBlocksResumeBeforeReexecutingEntry() throws Exception {
        var fixture = new Fixture();
        fixture.crashAfterSave.set(true);
        var controller = fixture.controller();
        fixture.interruptedAsk(controller);
        String turn = fixture.users.get(0).turnId();
        fixture.invalidArchive.set(true);

        var status = controller.status("thread", turn);
        assertEquals("UNRECOVERABLE_RESULT", status.get("resume_status"));
        assertEquals(false, status.get("can_resume"));
        assertEquals("UNRECOVERABLE_RESULT", fixture.controller().resume("thread", turn).get("resume_status"));
        assertEquals(1, fixture.modelCalls.get());
        assertEquals(1, fixture.savedRows.get());
    }

    private static final class Fixture {
        private final ObjectMapper mapper = new ObjectMapper();
        private final ConversationEventStore events = mock(ConversationEventStore.class);
        private final WorkingContext context = mock(WorkingContext.class);
        private final ChatClient.Builder builder = mock(ChatClient.Builder.class);
        private final ChatClient client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        private final ResearchRunGuard guard = mock(ResearchRunGuard.class);
        private final MemorySaver saver = new MemorySaver();
        private final List<ConversationEventStore.StoredEvent> users = new ArrayList<>();
        private final AtomicReference<ConversationEventStore.DirectAnswer> saved = new AtomicReference<>();
        private final AtomicInteger savedRows = new AtomicInteger();
        private final AtomicInteger modelCalls = new AtomicInteger();
        private final AtomicBoolean crashAfterSave = new AtomicBoolean();
        private final AtomicBoolean crashBeforeResult = new AtomicBoolean();
        private final AtomicBoolean failSave = new AtomicBoolean();
        private final AtomicBoolean invalidArchive = new AtomicBoolean();

        private Fixture() {
            when(builder.build()).thenReturn(client);
            when(context.prepare(anyString(), anyString(), anyLong(), anyString(), anyString()))
                    .thenReturn(new Prompt("prompt"));
            when(client.prompt(any(Prompt.class)).call().chatResponse()).thenAnswer(invocation -> {
                modelCalls.incrementAndGet();
                if (crashBeforeResult.getAndSet(false)) throw new SimulatedCrash();
                return ChatResponses.of("{\"route\":\"DIRECT\",\"researchMode\":\"SIMPLE\","
                        + "\"answer\":\"Hello.\",\"searchQuery\":\"\"}");
            });
            when(events.appendUser(anyString(), anyString(), anyString())).thenAnswer(invocation -> {
                users.add(new ConversationEventStore.StoredEvent(1, invocation.getArgument(1),
                        ConversationEventStore.EventType.USER_MESSAGE, null,
                        mapper.valueToTree(Map.of("text", "Say hello."))));
                return 1L;
            });
            when(events.latestUser(eq("thread"), anyString())).thenAnswer(invocation -> users.stream().findFirst());
            when(events.findDirectAnswer(anyString(), anyString(), anyLong())).thenAnswer(invocation -> {
                if (invalidArchive.get()) throw new ConversationEventStore.InvalidDirectAnswer("旧正文或损坏结果");
                return Optional.ofNullable(saved.get());
            });
            when(events.saveDirectAnswer(anyString(), anyString(), anyLong(), any())).thenAnswer(invocation -> {
                if (failSave.get()) throw new IllegalStateException("write failed");
                ConversationEventStore.DirectAnswer result = invocation.getArgument(3);
                if (saved.compareAndSet(null, result)) savedRows.incrementAndGet();
                return saved.get();
            });
            when(guard.tryAcquire("thread")).thenAnswer(invocation -> Optional.of(mock(ResearchRunGuard.Lease.class)));
        }

        private ResearchController controller() throws Exception {
            var node = new EntryNode(builder, context, events);
            var graph = new StateGraph(KeyStrategy.builder().defaultStrategy(KeyStrategy.REPLACE).build())
                    .addNode("entry", node_async(state -> {
                        var updates = node.apply(state);
                        if (crashAfterSave.getAndSet(false)) throw new SimulatedCrash();
                        return updates;
                    }))
                    .addEdge(START, "entry")
                    .addConditionalEdges("entry", edge_async(state -> state.value("route", "")), Map.of("DIRECT", END))
                    .compile(CompileConfig.builder().saverConfig(SaverConfig.builder().register(saver).build()).build());
            return new ResearchController(graph, events, guard, null);
        }

        private void interruptedAsk(ResearchController controller) {
            try { controller.ask("Say hello.", "thread"); }
            catch (SimulatedCrash expected) { /* 研究图可能向上传递测试注入的进程故障。 */ }
            assertEquals(1, users.size());
        }
    }
}
