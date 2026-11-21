package com.dataresearch.agent.controller;

import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.service.ResearchEventStream;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ResearchControllerEventsTest {

    private final ResearchEventStream stream = mock(ResearchEventStream.class);
    private final ResearchController controller = new ResearchController(null, mock(ConversationEventStore.class),
            null, null, null, null, stream);

    @Test
    void resumesFromTheLaterOfLastEventIdAndAfterAndDisablesProxyBuffering() {
        SseEmitter emitter = new SseEmitter();
        when(stream.open(eq("thread"), eq("turn"), anyLong(), any())).thenReturn(emitter);

        var response = controller.events("thread", "turn", 5, "9");

        verify(stream).open(eq("thread"), eq("turn"), eq(9L), any());
        assertSame(emitter, response.getBody());
        assertEquals(MediaType.TEXT_EVENT_STREAM, response.getHeaders().getContentType());
        assertEquals("no-cache, no-transform", response.getHeaders().getFirst(HttpHeaders.CACHE_CONTROL));
        assertEquals("no", response.getHeaders().getFirst("X-Accel-Buffering"));

        controller.events("thread", "turn", 12, "9");
        verify(stream).open(eq("thread"), eq("turn"), eq(12L), any());
    }

    @Test
    void ignoresMalformedLastEventIds() {
        assertEquals(0, ResearchController.cursor(null));
        assertEquals(0, ResearchController.cursor("abc"));
        assertEquals(0, ResearchController.cursor("-3"));
        assertEquals(0, ResearchController.cursor("1".repeat(30)));
        assertEquals(42, ResearchController.cursor(" 42 "));
    }

    @Test
    void requiresATurnAndAnEnabledStream() {
        var missingTurn = assertThrows(ResponseStatusException.class, () -> controller.events("thread", " ", 0, null));
        assertEquals(400, missingTurn.getStatusCode().value());
        verify(stream, never()).open(anyString(), anyString(), anyLong(), any());

        var disabled = new ResearchController(null, mock(ConversationEventStore.class), null, null, null, null, null);
        assertEquals(501, assertThrows(ResponseStatusException.class,
                () -> disabled.events("thread", "turn", 0, null)).getStatusCode().value());
    }
}