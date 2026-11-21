package com.dataresearch.agent.service;

import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.context.ConversationEventStore.EventType;
import com.dataresearch.agent.context.ConversationEventStore.TurnEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ResearchEventStreamTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final List<TurnEvent> stored = new CopyOnWriteArrayList<>();
    private final AtomicInteger reads = new AtomicInteger();
    private final AtomicInteger statusCalls = new AtomicInteger();
    private final AtomicReference<String> state = new AtomicReference<>("RUNNING");
    private final ConversationEventStore events = mock(ConversationEventStore.class);
    private final List<RecordingEmitter> emitters = new CopyOnWriteArrayList<>();
    private ResearchEventStream stream;

    @AfterEach
    void tearDown() {
        if (stream != null) stream.destroy();
    }

    @Test
    void replaysSavedEventsThenPushesNewOnesAndEndsWhenTheRunFinishes() {
        stream = stream(4, 60_000);
        add(EventType.TOOL_CALL, "{\"toolName\":\"ai_web_search\",\"arguments\":{\"query\":\"milvus release\"}}");
        add(EventType.TOOL_RESULT, "{\"success\":true,\"result\":{\"provider\":\"tavily\",\"sources\":[]}}");

        RecordingEmitter emitter = open(0);
        await(() -> emitter.ids().size() == 2);
        add(EventType.ASSISTANT_MESSAGE, "{\"node\":\"final_answer\",\"text\":\"answer\"}");
        state.set("COMPLETED");
        await(() -> emitter.completed);

        assertEquals(List.of(1L, 2L, 3L), emitter.ids());
        List<String> names = emitter.names();
        assertEquals("progress", names.stream().filter(name -> !name.equals("event")).findFirst().orElseThrow());
        assertEquals("end", names.get(names.size() - 1));
        assertTrue(emitter.text().contains("retry:3000"), "first progress tells the browser how fast to reconnect");
        assertTrue(emitter.last().contains("\"resume_status\":\"COMPLETED\""));
        assertFalse(emitter.text().contains("\"text\":\"answer\""), "answer text is not pushed with progress");
        await(() -> stream.availableSlots() == 4);
    }

    @Test
    void resumesAfterTheLastEventIdTheBrowserAlreadyHas() {
        stream = stream(4, 60_000);
        for (int i = 0; i < 3; i++) add(EventType.LLM_CALL, "{\"stage\":\"EntryNode\",\"attempt\":1}");
        state.set("COMPLETED");

        RecordingEmitter emitter = open(2);
        await(() -> emitter.completed);

        assertEquals(List.of(3L), emitter.ids());
    }

    @Test
    void sendsHeartbeatsWhileIdleAndRepeatsProgressOnlyWhenItChanges() {
        stream = stream(4, 60);
        RecordingEmitter emitter = open(0);

        await(() -> emitter.text().contains(":ping"));
        await(() -> statusCalls.get() >= 3);

        assertEquals(1, emitter.names().stream().filter("progress"::equals).count());
        assertFalse(emitter.completed);
    }

    @Test
    void browserDisconnectOnlyStopsThePushAndReleasesTheSlot() {
        stream = stream(1, 60_000);
        add(EventType.LLM_CALL, "{\"stage\":\"EntryNode\",\"attempt\":1}");
        RecordingEmitter emitter = open(0);
        emitter.failSends = true;
        add(EventType.LLM_RESULT, "{\"outcome\":\"OK\",\"durationMillis\":5}");

        await(() -> stream.availableSlots() == 1);
        int readsAfterClose = reads.get();
        sleep(80);

        assertEquals(readsAfterClose, reads.get(), "no more database reads after the browser is gone");
        assertEquals("RUNNING", state.get(), "the research run itself is untouched");
    }

    @Test
    void rejectsStreamsBeyondTheLimitUntilOneEnds() {
        stream = stream(1, 60_000);
        RecordingEmitter first = open(0);

        ResponseStatusException rejected = assertThrows(ResponseStatusException.class, () -> open(0));
        assertEquals(503, rejected.getStatusCode().value());

        state.set("STOPPED");
        await(() -> first.completed);
        await(() -> stream.availableSlots() == 1);
        open(0);
    }

    @Test
    void databaseFailureEndsTheConnectionSoTheBrowserReconnects() {
        stream = stream(2, 60_000);
        when(events.turnEvents(eq("thread"), eq("turn"), anyLong(), anyInt())).thenThrow(new IllegalStateException("db down"));

        RecordingEmitter emitter = open(0);

        await(() -> emitter.completed);
        await(() -> stream.availableSlots() == 2);
    }

    private ResearchEventStream stream(int maxStreams, long heartbeatMillis) {
        when(events.turnEvents(eq("thread"), eq("turn"), anyLong(), anyInt())).thenAnswer(call -> {
            reads.incrementAndGet();
            long after = call.getArgument(2);
            int limit = call.getArgument(3);
            return stored.stream().filter(event -> event.id() > after).limit(limit).toList();
        });
        return new ResearchEventStream(events, maxStreams, 10, 20, heartbeatMillis, System::currentTimeMillis,
                timeout -> {
                    RecordingEmitter emitter = new RecordingEmitter();
                    emitters.add(emitter);
                    return emitter;
                }, 60_000);
    }

    private RecordingEmitter open(long after) {
        stream.open("thread", "turn", after, () -> {
            statusCalls.incrementAndGet();
            return Map.of("thread_id", "thread", "turn_id", "turn", "resume_status", state.get(),
                    "next_node", "research_tasks", "tool_call_count", 1, "result", Map.of("answer", "large result"));
        });
        return emitters.get(emitters.size() - 1);
    }

    private void add(EventType type, String payload) {
        try {
            stored.add(new TurnEvent(stored.size() + 1, type, "call-" + stored.size(), JSON.readTree(payload),
                    OffsetDateTime.parse("2026-11-20T10:00:00Z")));
        }
        catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static void await(BooleanSupplier condition) {
        long deadline = System.currentTimeMillis() + 3000;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > deadline) throw new AssertionError("condition not met in time");
            sleep(5);
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        }
        catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }

    /** 记录发送的 SSE 文本；failSends 模拟浏览器已断开。 */
    static final class RecordingEmitter extends SseEmitter {
        private final List<String> sent = new CopyOnWriteArrayList<>();
        volatile boolean failSends;
        volatile boolean completed;

        @Override
        public void send(SseEventBuilder builder) throws IOException {
            if (failSends) throw new IOException("Broken pipe");
            StringBuilder text = new StringBuilder();
            for (var part : builder.build()) {
                Object data = part.getData();
                text.append(data instanceof String value ? value : JSON.writeValueAsString(data));
            }
            sent.add(text.toString());
        }

        @Override
        public synchronized void complete() {
            completed = true;
            super.complete();
        }

        String text() { return String.join("", sent); }

        String last() { return sent.get(sent.size() - 1); }

        List<Long> ids() {
            List<Long> ids = new ArrayList<>();
            Matcher matcher = Pattern.compile("(?m)^id:(\\d+)$").matcher(text());
            while (matcher.find()) ids.add(Long.parseLong(matcher.group(1)));
            return ids;
        }

        List<String> names() {
            List<String> names = new ArrayList<>();
            Matcher matcher = Pattern.compile("(?m)^event:(\\w+)$").matcher(text());
            while (matcher.find()) names.add(matcher.group(1));
            return names;
        }
    }
}