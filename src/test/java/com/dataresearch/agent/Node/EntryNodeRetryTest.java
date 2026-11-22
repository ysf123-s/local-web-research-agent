package com.dataresearch.agent.Node;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.context.WorkingContext;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.Map;
import java.util.Optional;

import static com.dataresearch.agent.support.ChatResponses.of;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class EntryNodeRetryTest {

    private final ChatClient.Builder builder = mock(ChatClient.Builder.class);
    private final ChatClient client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
    private final WorkingContext context = mock(WorkingContext.class);
    private final ConversationEventStore events = mock(ConversationEventStore.class);
    private final OverAllState state = new OverAllState(Map.of("input", "什么是 RRF？", "thread_id", "thread",
            "turn_id", "turn", "current_user_event_id", 1L));

    EntryNodeRetryTest() {
        when(builder.build()).thenReturn(client);
        when(context.prepare(anyString(), anyString(), anyLong(), anyString(), anyString()))
                .thenReturn(new Prompt("prompt"));
        when(events.findDirectAnswer(anyString(), anyString(), anyLong())).thenReturn(Optional.empty());
        when(events.saveDirectAnswer(anyString(), anyString(), anyLong(), any()))
                .thenAnswer(invocation -> invocation.getArgument(3));
    }

    @Test
    void malformedJsonIsRequestedOnceMore() {
        // 评测中出现过的失败：answer 里出现 JSON 不允许的转义 \( ，整轮因此失败。
        when(client.prompt(any(Prompt.class)).call().chatResponse()).thenReturn(
                of("{\"route\":\"DIRECT\",\"researchMode\":\"SIMPLE\",\"answer\":\"RRF \\(倒数排名\",\"searchQuery\":\"\"}"),
                of("{\"route\":\"DIRECT\",\"researchMode\":\"SIMPLE\",\"answer\":\"RRF 按名次倒数合并\",\"searchQuery\":\"\"}"));

        var result = new EntryNode(builder, context, events).apply(state);

        assertEquals("DIRECT", result.get("route"));
        assertEquals("RRF 按名次倒数合并", result.get("answer"));
    }

    @Test
    void invalidRouteIsAlsoRetriedAndTwoFailuresStopTheTurn() {
        when(client.prompt(any(Prompt.class)).call().chatResponse()).thenReturn(
                of("not json"),
                of("{\"route\":\"MOON\",\"researchMode\":\"SIMPLE\",\"answer\":\"\",\"searchQuery\":\"rrf\"}"));

        var error = assertThrows(IllegalStateException.class,
                () -> new EntryNode(builder, context, events).apply(state));

        assertTrue(error.getMessage().contains("连续 2 次"), error.getMessage());
        assertTrue(error.getMessage().contains("MOON"), error.getMessage());
    }
}
