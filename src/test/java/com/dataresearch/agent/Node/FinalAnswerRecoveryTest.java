package com.dataresearch.agent.Node;

import com.alibaba.cloud.ai.graph.CompiledGraph;
import com.alibaba.cloud.ai.graph.CompileConfig;
import com.alibaba.cloud.ai.graph.KeyStrategy;
import com.alibaba.cloud.ai.graph.StateGraph;
import com.alibaba.cloud.ai.graph.checkpoint.config.SaverConfig;
import com.alibaba.cloud.ai.graph.checkpoint.savers.MemorySaver;
import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.context.WorkingContext;
import com.dataresearch.agent.support.BudgetedPrompts;
import com.dataresearch.agent.controller.ResearchController;
import com.dataresearch.agent.service.AiSearchService;
import com.dataresearch.agent.service.ResearchRunGuard;
import com.dataresearch.agent.service.ResearchTaskProgressStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static com.alibaba.cloud.ai.graph.StateGraph.START;
import static com.alibaba.cloud.ai.graph.StateGraph.END;
import static com.alibaba.cloud.ai.graph.action.AsyncNodeAction.node_async;
import static com.dataresearch.agent.support.ChatResponses.of;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 使用真实最终回答节点、控制器和研究图；进程终止和外部持久化由测试控制。 */
class FinalAnswerRecoveryTest {
    private static final class SimulatedCrash extends Error { }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void committedAnswerSurvivesGraphRebuildWithoutAnotherModelCall(boolean partial) throws Exception {
        var fixture = new Fixture(partial);
        fixture.crashAfterSave.set(true);
        var first = fixture.controller();
        fixture.interruptedAsk(first);
        String turn = fixture.users.get(0).turnId();
        assertEquals("final_answer", first.status("thread", turn).get("next_node"));
        assertEquals(1, fixture.modelCalls.get());
        assertEquals(1, fixture.savedRows.get());

        var rebuilt = fixture.controller();
        var result = rebuilt.resume("thread", turn);

        fixture.saved.get().forEach((key, value) -> assertEquals(fixture.mapper.valueToTree(value),
                fixture.mapper.valueToTree(result.get(key)), key));
        assertEquals(partial ? "PARTIAL" : "SUCCESS", result.get("execution_status"));
        assertEquals(partial ? "upstream error" : "", result.get("execution_error"));
        assertEquals(turn, result.get("turn_id"));
        assertEquals(1, fixture.users.size());
        assertEquals(1, fixture.modelCalls.get());
        assertEquals(1, fixture.savedRows.get());
        assertEquals("COMPLETED", rebuilt.status("thread", turn).get("resume_status"));
        assertEquals(result, rebuilt.resume("thread", turn));
        assertEquals(1, fixture.modelCalls.get());
        verify(fixture.events, times(1)).saveFinalAnswer(eq("thread"), eq(turn), eq(1L), any());
    }

    @Test
    void crashBeforeCommittingResultAllowsRegeneration() throws Exception {
        var fixture = new Fixture(false);
        fixture.crashBeforeResult.set(true);
        fixture.interruptedAsk(fixture.controller());
        assertNull(fixture.saved.get());
        assertEquals(0, fixture.savedRows.get());

        var result = fixture.controller().resume("thread", fixture.users.get(0).turnId());

        assertEquals("SUCCESS", result.get("execution_status"));
        assertEquals(2, fixture.modelCalls.get());
        assertEquals(1, fixture.savedRows.get());
    }

    @Test
    void databaseWriteFailureDoesNotSaveAFinishedGraphState() throws Exception {
        var fixture = new Fixture(false);
        fixture.failSave.set(true);
        var controller = fixture.controller();
        assertEquals("FAILED", controller.ask("question", "thread").get("execution_status"));
        assertNull(fixture.saved.get());
        String turn = fixture.users.get(0).turnId();
        assertEquals("final_answer", controller.status("thread", turn).get("next_node"));
        fixture.failSave.set(false);

        assertEquals("SUCCESS", fixture.controller().resume("thread", turn).get("execution_status"));
        assertEquals(1, fixture.savedRows.get());
    }

    private static final class Fixture {
        private final ObjectMapper mapper = new ObjectMapper();
        private final ConversationEventStore events = mock(ConversationEventStore.class);
        private final WorkingContext context = mock(WorkingContext.class);
        private final ChatClient.Builder builder = mock(ChatClient.Builder.class);
        private final ChatClient client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        private final ResearchRunGuard guard = mock(ResearchRunGuard.class);
        private final ResearchTaskProgressStore progress = mock(ResearchTaskProgressStore.class);
        private final MemorySaver saver = new MemorySaver();
        private final List<ConversationEventStore.StoredEvent> users = new ArrayList<>();
        private final AtomicReference<Map<String, Object>> saved = new AtomicReference<>();
        private final AtomicInteger modelCalls = new AtomicInteger();
        private final AtomicInteger savedRows = new AtomicInteger();
        private final AtomicBoolean crashAfterSave = new AtomicBoolean();
        private final AtomicBoolean crashBeforeResult = new AtomicBoolean();
        private final AtomicBoolean failSave = new AtomicBoolean();
        private final boolean partial;
        private final AiSearchService.WebSource source = AiSearchService.WebSource.verified(
                "official", "https://example.org/value", "fragment", "", "The value is 25.");

        @SuppressWarnings("unchecked")
        private Fixture(boolean partial) {
            this.partial = partial;
            when(builder.build()).thenReturn(client);
            BudgetedPrompts.withoutHistory(context);
            when(client.prompt(any(Prompt.class)).call().chatResponse()).thenAnswer(invocation -> {
                modelCalls.incrementAndGet();
                if (crashBeforeResult.getAndSet(false)) throw new SimulatedCrash();
                return of("{\"claims\":[{\"text\":\"The value is 25.\",\"evidenceIds\":[\""
                        + source.evidenceId() + "\"]}],\"unresolved\":\"\"}");
            });
            when(events.appendUser(anyString(), anyString(), anyString())).thenAnswer(invocation -> {
                users.add(new ConversationEventStore.StoredEvent(1, invocation.getArgument(1),
                        ConversationEventStore.EventType.USER_MESSAGE, null, mapper.valueToTree(Map.of("text", "question"))));
                return 1L;
            });
            when(events.latestUser(eq("thread"), anyString())).thenAnswer(invocation -> users.stream().findFirst());
            when(events.findFinalAnswer(anyString(), anyString(), anyLong())).thenAnswer(invocation -> Optional.ofNullable(saved.get()));
            when(events.saveFinalAnswer(anyString(), anyString(), anyLong(), any())).thenAnswer(invocation -> {
                if (failSave.get()) throw new IllegalStateException("write failed");
                Map<String, Object> frozen = mapper.readValue(mapper.writeValueAsString(invocation.getArgument(3)), Map.class);
                if (saved.compareAndSet(null, frozen)) savedRows.incrementAndGet();
                return saved.get();
            });
            when(guard.tryAcquire("thread")).thenAnswer(invocation -> Optional.of(mock(ResearchRunGuard.Lease.class)));
            when(progress.status(anyString(), anyString())).thenReturn(Map.of());
        }

        private ResearchController controller() throws Exception {
            var node = new FinalAnswerNode(builder, context, events, mapper);
            CompiledGraph graph = new StateGraph(KeyStrategy.builder().defaultStrategy(KeyStrategy.REPLACE).build())
                    .addNode("evidence_fixture", node_async(state -> Map.of("route", "WEB",
                            "web_evidence", mapper.convertValue(List.of(source), List.class),
                            "execution_status", partial ? "PARTIAL" : "RUNNING", "execution_error", partial ? "upstream error" : "")))
                    .addNode("final_answer", node_async(state -> {
                        var updates = node.apply(state);
                        // 存储调用已成功返回，但研究图尚未为该节点保存状态。
                        if (crashAfterSave.getAndSet(false)) throw new SimulatedCrash();
                        return updates;
                    }))
                    .addEdge(START, "evidence_fixture").addEdge("evidence_fixture", "final_answer").addEdge("final_answer", END)
                    .compile(CompileConfig.builder().saverConfig(SaverConfig.builder().register(saver).build()).build());
            return new ResearchController(graph, events, guard, progress);
        }

        private void interruptedAsk(ResearchController controller) {
            try { controller.ask("question", "thread"); }
            catch (SimulatedCrash expected) { /* 真实研究图可能直接向上传递测试控制的 Error。 */ }
            assertEquals(1, users.size());
        }
    }
}
