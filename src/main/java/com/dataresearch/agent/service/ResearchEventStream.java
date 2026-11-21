package com.dataresearch.agent.service;

import com.dataresearch.agent.context.ConversationEventStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongFunction;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * 用 SSE 推送一轮研究的进度。事件先写入 conversation_event 再推送，推送内容只来自数据库，
 * 所以前端看到的步骤与事件档案一致；SSE 的 id 就是事件编号，断线后浏览器带 Last-Event-ID 重连，从断点继续。
 * 研究在 /ask 的请求线程里执行，浏览器断开只结束推送，不会停止研究。
 */
@Component
public class ResearchEventStream implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(ResearchEventStream.class);
    static final Set<String> BUSY = Set.of("RUNNING", "STOPPING");
    private static final List<String> PROGRESS_KEYS = List.of("thread_id", "turn_id", "resume_status", "can_resume",
            "execution_status", "execution_error", "resume_error", "next_node", "tool_call_count", "task_progress");
    private static final int BATCH = 200;
    private static final long RECONNECT_MILLIS = 3000;

    private final ConversationEventStore events;
    private final ScheduledExecutorService scheduler;
    private final Semaphore slots;
    private final long pollMillis;
    private final long statusMillis;
    private final long heartbeatMillis;
    private final LongSupplier clock;
    private final LongFunction<SseEmitter> emitters;
    private final long timeoutMillis;

    @Autowired
    public ResearchEventStream(ConversationEventStore events,
            @Value("${research.events.max-streams:32}") int maxStreams,
            @Value("${research.events.timeout-millis:540000}") long timeoutMillis) {
        this(events, maxStreams, 500, 1500, 15_000, System::currentTimeMillis,
                timeout -> new SseEmitter(timeout), timeoutMillis);
    }

    ResearchEventStream(ConversationEventStore events, int maxStreams, long pollMillis, long statusMillis,
            long heartbeatMillis, LongSupplier clock, LongFunction<SseEmitter> emitters, long timeoutMillis) {
        if (maxStreams < 1 || pollMillis < 1 || statusMillis < 1 || heartbeatMillis < 1 || timeoutMillis < 1) {
            throw new IllegalArgumentException("事件推送配置不正确");
        }
        this.events = events;
        this.slots = new Semaphore(maxStreams);
        this.pollMillis = pollMillis;
        this.statusMillis = statusMillis;
        this.heartbeatMillis = heartbeatMillis;
        this.clock = clock;
        this.emitters = emitters;
        this.timeoutMillis = timeoutMillis;
        this.scheduler = Executors.newScheduledThreadPool(2, runnable -> {
            Thread thread = new Thread(runnable, "research-events");
            thread.setDaemon(true);
            return thread;
        });
    }

    /**
     * 打开一路推送：先补发 afterId 之后已保存的事件，再按固定间隔读取新事件；
     * status 返回 RUNNING/STOPPING 以外的状态时，补读剩余事件、发送 end 并关闭。
     */
    public SseEmitter open(String threadId, String turnId, long afterId, Supplier<Map<String, Object>> status) {
        if (!slots.tryAcquire()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "进度推送连接过多，请稍后重试");
        }
        SseEmitter emitter = emitters.apply(timeoutMillis);
        Subscription subscription = new Subscription(threadId, turnId, afterId, status, emitter);
        emitter.onCompletion(subscription::close);
        emitter.onError(error -> subscription.close());
        emitter.onTimeout(() -> {
            // 到达单次连接时长后正常结束，浏览器会带 Last-Event-ID 自动重连。
            subscription.close();
            emitter.complete();
        });
        subscription.future = scheduler.scheduleWithFixedDelay(subscription, 0, pollMillis, TimeUnit.MILLISECONDS);
        if (subscription.closed.get()) subscription.future.cancel(false);
        return emitter;
    }

    int availableSlots() { return slots.availablePermits(); }

    @Override
    public void destroy() { scheduler.shutdownNow(); }

    /** 发送失败说明浏览器已断开或连接已结束。 */
    private static final class ClientGone extends RuntimeException {
        ClientGone(Throwable cause) { super(cause); }
    }

    private final class Subscription implements Runnable {
        private final String threadId;
        private final String turnId;
        private final Supplier<Map<String, Object>> status;
        private final SseEmitter emitter;
        private final AtomicBoolean closed = new AtomicBoolean();
        private volatile ScheduledFuture<?> future;
        private long cursor;
        private long lastStatusAt = Long.MIN_VALUE;
        private long lastSentAt;
        private Map<String, Object> lastProgress;

        Subscription(String threadId, String turnId, long afterId, Supplier<Map<String, Object>> status,
                SseEmitter emitter) {
            this.threadId = threadId;
            this.turnId = turnId;
            this.cursor = Math.max(0, afterId);
            this.status = status;
            this.emitter = emitter;
            this.lastSentAt = clock.getAsLong();
        }

        @Override
        public void run() {
            if (closed.get()) return;
            try {
                long now = clock.getAsLong();
                boolean sent = drain();
                if (sent || lastStatusAt == Long.MIN_VALUE || now - lastStatusAt >= statusMillis) {
                    lastStatusAt = now;
                    Map<String, Object> progress = progress(status.get());
                    if (!progress.equals(lastProgress)) {
                        SseEmitter.SseEventBuilder event = SseEmitter.event().name("progress")
                                .data(progress, MediaType.APPLICATION_JSON);
                        send(lastProgress == null ? event.reconnectTime(RECONNECT_MILLIS) : event);
                        lastProgress = progress;
                    }
                    if (!BUSY.contains(String.valueOf(progress.get("resume_status")))) {
                        // 结束前补读一次：最终回答等事件在状态变为结束之前已经提交。
                        drain();
                        send(SseEmitter.event().name("end").data(progress, MediaType.APPLICATION_JSON));
                        close();
                        emitter.complete();
                        return;
                    }
                }
                if (now - lastSentAt >= heartbeatMillis) send(SseEmitter.event().comment("ping"));
            }
            catch (ClientGone gone) {
                close();
            }
            catch (RuntimeException failure) {
                // 数据库暂时不可用等情况：结束本次连接，浏览器会带 Last-Event-ID 重连。
                log.warn("进度推送失败 thread={} turn={}: {}", threadId, turnId, failure.toString());
                close();
                emitter.complete();
            }
        }

        private boolean drain() {
            boolean any = false;
            while (true) {
                List<ConversationEventStore.TurnEvent> batch = events.turnEvents(threadId, turnId, cursor, BATCH);
                for (ConversationEventStore.TurnEvent event : batch) {
                    send(SseEmitter.event().id(Long.toString(event.id())).name("event")
                            .data(ResearchEventView.of(event), MediaType.APPLICATION_JSON));
                    cursor = event.id();
                    any = true;
                }
                if (batch.size() < BATCH) return any;
            }
        }

        private void send(SseEmitter.SseEventBuilder event) {
            try {
                emitter.send(event);
                lastSentAt = clock.getAsLong();
            }
            catch (IOException | IllegalStateException exception) {
                throw new ClientGone(exception);
            }
        }

        private Map<String, Object> progress(Map<String, Object> status) {
            Map<String, Object> progress = new LinkedHashMap<>();
            for (String key : PROGRESS_KEYS) {
                if (status.containsKey(key)) progress.put(key, status.get(key));
            }
            return progress;
        }

        void close() {
            if (!closed.compareAndSet(false, true)) return;
            ScheduledFuture<?> current = future;
            if (current != null) current.cancel(false);
            slots.release();
        }
    }
}