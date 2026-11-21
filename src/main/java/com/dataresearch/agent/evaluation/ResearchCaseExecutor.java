package com.dataresearch.agent.evaluation;

import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.service.ResearchService;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 在同一进程里调用 ResearchService.ask，与 HTTP 接口走同一条代码路径；结束后从事件档案读取本轮全部事件。
 * 超时后登记停止，再等一段时间让节点检查到停止标记后返回。
 */
public final class ResearchCaseExecutor implements EvaluationSession.CaseExecutor, AutoCloseable {

    private static final int PAGE = 500;

    private final ResearchService research;
    private final ConversationEventStore events;
    private final Duration stopGrace;
    private final ExecutorService pool = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "evaluation-case");
        thread.setDaemon(true);
        return thread;
    });

    public ResearchCaseExecutor(ResearchService research, ConversationEventStore events, Duration stopGrace) {
        this.research = research;
        this.events = events;
        this.stopGrace = stopGrace;
    }

    @Override
    public EvaluationSession.Execution execute(String question, String threadId, Duration timeout) {
        long start = System.nanoTime();
        Future<Map<String, Object>> future = pool.submit(() -> research.ask(question, threadId));
        Map<String, Object> response = null;
        String error = null;
        try {
            response = future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        }
        catch (TimeoutException exception) {
            error = "TIMEOUT: 超过 " + timeout.toSeconds() + " 秒未完成，已登记停止";
            events.latestUser(threadId, "").ifPresent(user -> research.stop(threadId, user.turnId()));
            try {
                response = future.get(stopGrace.toMillis(), TimeUnit.MILLISECONDS);
            }
            catch (Exception ignored) {
                future.cancel(true);
            }
        }
        catch (ExecutionException exception) {
            error = "EXCEPTION: " + exception.getCause();
        }
        catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            error = "EXCEPTION: 评测线程被中断";
        }
        long millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        String turnId = response != null && response.get("turn_id") != null
                && !String.valueOf(response.get("turn_id")).isBlank() ? String.valueOf(response.get("turn_id"))
                : events.latestUser(threadId, "").map(ConversationEventStore.StoredEvent::turnId).orElse("");
        return new EvaluationSession.Execution(response, turnId.isBlank() ? List.of() : turnEvents(threadId, turnId),
                turnId, millis, error);
    }

    @Override
    public boolean threadUsed(String threadId) {
        return events.latestUser(threadId, "").isPresent();
    }

    private List<ConversationEventStore.TurnEvent> turnEvents(String threadId, String turnId) {
        List<ConversationEventStore.TurnEvent> all = new ArrayList<>();
        long after = 0;
        while (true) {
            List<ConversationEventStore.TurnEvent> page = events.turnEvents(threadId, turnId, after, PAGE);
            all.addAll(page);
            if (page.size() < PAGE) return all;
            after = page.get(page.size() - 1).id();
        }
    }

    @Override
    public void close() {
        pool.shutdownNow();
    }
}
