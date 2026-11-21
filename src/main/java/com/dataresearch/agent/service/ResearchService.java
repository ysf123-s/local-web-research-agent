package com.dataresearch.agent.service;

import com.alibaba.cloud.ai.graph.CompiledGraph;
import com.alibaba.cloud.ai.graph.NodeOutput;
import com.alibaba.cloud.ai.graph.RunnableConfig;
import com.alibaba.cloud.ai.graph.state.StateSnapshot;
import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.context.WorkingContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;

import static com.alibaba.cloud.ai.graph.StateGraph.END;

/**
 * 提问、状态、停止和恢复的核心逻辑，HTTP 接口与 MCP 工具共用。
 * ask 在调用线程里同步执行；start 先登记问题，再交给后台线程执行，立即返回轮次编号。
 */
@Service
public class ResearchService implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(ResearchService.class);
    private static final int DEFAULT_BACKGROUND_RUNS = 2;

    private final CompiledGraph researchGraph;
    private final ConversationEventStore eventStore;
    private final ResearchRunGuard guard;
    private final ResearchTaskProgressStore progressStore;
    private final ResearchStopStore stopStore;
    private final WorkingContext workingContext;
    private final Semaphore backgroundSlots;
    private ExecutorService background;

    public ResearchService(CompiledGraph researchGraph, ConversationEventStore eventStore,
            ResearchRunGuard guard, ResearchTaskProgressStore progressStore, ResearchStopStore stopStore,
            WorkingContext workingContext) {
        this(researchGraph, eventStore, guard, progressStore, stopStore, workingContext, DEFAULT_BACKGROUND_RUNS);
    }

    @Autowired
    public ResearchService(CompiledGraph researchGraph, ConversationEventStore eventStore,
            ResearchRunGuard guard, ResearchTaskProgressStore progressStore, ResearchStopStore stopStore,
            WorkingContext workingContext,
            @Value("${research.mcp.max-background-runs:2}") int maxBackgroundRuns) {
        if (maxBackgroundRuns < 1) throw new IllegalArgumentException("max-background-runs 必须大于 0");
        this.researchGraph = researchGraph;
        this.eventStore = eventStore;
        this.guard = guard;
        this.progressStore = progressStore;
        this.stopStore = stopStore;
        this.workingContext = workingContext;
        this.backgroundSlots = new Semaphore(maxBackgroundRuns);
    }

    public Map<String, Object> ask(String question, String threadId) {
        if (guard == null) return askUnlocked(question, threadId);
        // 同一会话只能有一个执行，避免重复点击启动两次研究。
        Optional<ResearchRunGuard.Lease> lease = guard.tryAcquire(threadId);
        if (lease.isEmpty()) return busy(threadId);
        try (var ignored = lease.get()) {
            Map<String, Object> blocked = unfinished(threadId);
            if (blocked != null) return blocked;
            return askUnlocked(question, threadId);
        }
    }

    /**
     * 后台启动：在调用线程里抢会话锁、检查上一轮并保存问题，然后把执行锁交给后台线程，
     * 立即返回轮次编号；之后用 status 查询进度和结果。后台线程数有上限，满了直接返回 BUSY。
     */
    public Map<String, Object> start(String question, String threadId) {
        if (guard == null) throw new IllegalStateException("后台启动研究需要数据库执行锁");
        if (!backgroundSlots.tryAcquire()) {
            return unavailable(threadId, "", "BUSY", "后台研究数已达上限，请稍后再试");
        }
        boolean handedOff = false;
        try {
            Optional<ResearchRunGuard.Lease> lease = guard.tryAcquire(threadId);
            if (lease.isEmpty()) return busy(threadId);
            try {
                Map<String, Object> blocked = unfinished(threadId);
                if (blocked != null) return blocked;
                String turnId = UUID.randomUUID().toString();
                long currentUserEventId = eventStore.appendUser(threadId, turnId, question);
                ResearchRunGuard.Lease held = lease.get();
                executor().execute(() -> {
                    try (held) {
                        Map<String, Object> result = run(question, threadId, turnId, currentUserEventId);
                        log.info("后台研究结束 thread={} turn={} status={}", threadId, turnId,
                                result.get("execution_status"));
                    }
                    catch (RuntimeException exception) {
                        log.warn("后台研究失败 thread={} turn={}: {}", threadId, turnId, exception.toString());
                    }
                    finally {
                        backgroundSlots.release();
                    }
                });
                handedOff = true;
                Map<String, Object> started = new LinkedHashMap<>();
                started.put("thread_id", threadId);
                started.put("turn_id", turnId);
                started.put("resume_status", "RUNNING");
                started.put("execution_status", "RUNNING");
                return started;
            }
            finally {
                if (!handedOff) lease.get().close();
            }
        }
        finally {
            if (!handedOff) backgroundSlots.release();
        }
    }

    private Map<String, Object> busy(String threadId) {
        // 进入表示抢锁失败
        // 这里是查最新的一轮的提问
        var latest = eventStore.latestUser(threadId, "");
        if (latest.isPresent() && stopped(threadId, latest.get().turnId())) {
            return stoppedResponse(threadId, latest.get().turnId(), "STOPPING");
        }
        return unavailable(threadId, "", "RUNNING", "此会话正在执行，请勿重复启动");
    }

    private Map<String, Object> unfinished(String threadId) {
        // 此时启动新一轮会覆盖该会话唯一可以安全继续的位置。
        var latest = eventStore.latestUser(threadId, "");
        if (latest.isPresent()) {
            var checkpoint = checkpoint(threadId, latest.get());
            // 去数据库查用户是否主动停止的
            if (!stopped(threadId, latest.get().turnId())
                    // 去查checkpoint是否有内容
                    && checkpoint.isPresent()
                    // 确认任务“确实卡在半路，没有正常竣工”
                    && !ended(checkpoint.get())) {
                return unavailable(threadId, latest.get().turnId(), "RESUMABLE", "上一轮尚未结束，请先继续原轮");
            }
        }
        return null;
    }

    private Map<String, Object> askUnlocked(String question, String threadId) {
        // threadId 复用整段会话，turnId 标识本轮；先存问题，事件编号用于确定上下文边界。
        String turnId = UUID.randomUUID().toString();
        long currentUserEventId = eventStore.appendUser(threadId, turnId, question);
        return run(question, threadId, turnId, currentUserEventId);
    }

    private Map<String, Object> run(String question, String threadId, String turnId, long currentUserEventId) {
        RunnableConfig config = RunnableConfig.builder()
                .threadId(threadId)
                .build();
        NodeOutput result;
        try (var contextRun = workingContext == null ? null
                : workingContext.openRun(threadId, turnId, currentUserEventId)) {
            // 把本轮输入交给研究图，等待各节点完成后统一返回结果。
            result = researchGraph
                    .invokeAndGetOutput(
                            Map.of("input", question, "thread_id", threadId, "turn_id", turnId,
                                    "current_user_event_id", currentUserEventId),
                            config)
                    .orElseThrow(() -> new IllegalStateException("图没有产生输出"));
        }
        catch (RuntimeException exception) {
            if (stopped(threadId, turnId)) return stoppedResponse(threadId, turnId, "STOPPED");
            Map<String, Object> failure = new LinkedHashMap<>();
            failure.put("execution_status", "FAILED");
            failure.put("execution_error", message(exception));
            failure.put("answer", "");
            failure.put("thread_id", threadId);
            failure.put("turn_id", turnId);
            return failure;
        }

        return response(result.state().data());
    }

    /** 查询运行状态和保存点，供前端轮询，不重新执行研究。 */
    public Map<String, Object> status(String threadId, String turnId) {
        var user = eventStore.latestUser(threadId, turnId);
        if (user.isEmpty()) return unavailable(threadId, turnId, "NOT_FOUND", "没有找到这一轮问题");
        var snapshot = checkpoint(threadId, user.get());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("thread_id", threadId);
        result.put("turn_id", user.get().turnId());
        boolean running = false;
        if (guard != null) {
            var lease = guard.tryAcquire(threadId);
            running = lease.isEmpty();
            if (lease.isPresent()) lease.get().close();
        }
        boolean current = eventStore.latestUser(threadId, "").map(event -> event.id() == user.get().id()).orElse(false);
        boolean complete = snapshot.isPresent() && ended(snapshot.get());
        boolean stopRequested = stopped(threadId, user.get().turnId());
        String invalidResult = null;
        if (!running && !complete && !stopRequested && current && snapshot.isPresent()) {
            invalidResult = invalidSavedAnswer(threadId, user.get(), snapshot.get());
        }
        String stopStatus = running && current ? "STOPPING" : "STOPPED";
        result.put("resume_status", complete ? "COMPLETED" : stopRequested ? stopStatus
                : running ? "RUNNING"
                : invalidResult != null ? "UNRECOVERABLE_RESULT"
                : snapshot.isEmpty() ? "NO_CHECKPOINT" : current ? "RESUMABLE" : "SUPERSEDED");
        result.put("can_resume", !running && !complete && !stopRequested
                && snapshot.isPresent() && current && invalidResult == null);
        if (stopRequested && !complete) result.put("execution_status", stopStatus);
        if (invalidResult != null) result.put("resume_error", invalidResult);
        result.put("checkpoint_id", snapshot.map(point -> point.config().checkPointId().orElse("")).orElse(""));
        result.put("next_node", snapshot.map(StateSnapshot::next).orElse(""));
        if (progressStore != null) result.putAll(progressStore.status(threadId, user.get().turnId()));
        if (complete) result.put("result", response(snapshot.get().state().data()));
        return result;
    }

    /** 登记停止请求；执行中的节点和任务在检查到标记后终止本轮。 */
    public Map<String, Object> stop(String threadId, String turnId) {
        if (guard == null || stopStore == null) throw new IllegalStateException("停止研究需要数据库执行锁和停止记录");
        var user = eventStore.latestUser(threadId, turnId);
        if (user.isEmpty()) return unavailable(threadId, turnId, "NOT_FOUND", "没有找到这一轮问题");
        var snapshot = checkpoint(threadId, user.get());
        if (snapshot.isPresent() && ended(snapshot.get())) return completedResponse(snapshot.get());
        if (!stopped(threadId, turnId)) {
            var latest = eventStore.latestUser(threadId, "").orElseThrow();
            if (latest.id() != user.get().id()) {
                return unavailable(threadId, turnId, "SUPERSEDED", "已有新轮次，不能停止旧轮");
            }
            stopStore.request(threadId, turnId);
        }
        // 旧执行会一直持有会话锁，直到当前节点及其工作线程返回。
        var lease = guard.tryAcquire(threadId);
        boolean running = lease.isEmpty();
        if (lease.isPresent()) lease.get().close();
        var after = checkpoint(threadId, user.get());
        if (after.isPresent() && ended(after.get())) return completedResponse(after.get());
        boolean current = eventStore.latestUser(threadId, "")
                .map(latest -> latest.id() == user.get().id()).orElse(false);
        return stoppedResponse(threadId, turnId, running && current ? "STOPPING" : "STOPPED");
    }

    /** 从原轮保存点继续执行，沿用原问题，不追加一条新的用户消息。 */
    public Map<String, Object> resume(String threadId, String turnId) {
        if (guard == null) throw new IllegalStateException("继续执行需要数据库执行锁");
        var lease = guard.tryAcquire(threadId);
        if (lease.isEmpty()) {
            if (stopped(threadId, turnId)) {
                boolean current = eventStore.latestUser(threadId, "")
                        .map(latest -> latest.turnId().equals(turnId)).orElse(false);
                return stoppedResponse(threadId, turnId, current ? "STOPPING" : "STOPPED");
            }
            return unavailable(threadId, turnId, "RUNNING", "此会话正在执行，请勿重复启动");
        }
        try (var ignored = lease.get()) {
            var user = eventStore.latestUser(threadId, turnId);
            if (user.isEmpty()) return unavailable(threadId, turnId, "NOT_FOUND", "没有找到这一轮问题");
            var snapshot = checkpoint(threadId, user.get());
            if (snapshot.isPresent() && ended(snapshot.get())) return response(snapshot.get().state().data());
            if (stopped(threadId, turnId)) return stoppedResponse(threadId, turnId, "STOPPED");
            if (snapshot.isEmpty()) return unavailable(threadId, turnId, "NO_CHECKPOINT", "此轮尚未形成有效保存点");
            var latest = eventStore.latestUser(threadId, "").orElseThrow();
            if (latest.id() != user.get().id()) {
                return unavailable(threadId, turnId, "SUPERSEDED", "已有新轮次，不能回退继续旧轮");
            }
            String invalidResult = invalidSavedAnswer(threadId, user.get(), snapshot.get());
            if (invalidResult != null) return unavailable(threadId, turnId, "UNRECOVERABLE_RESULT", invalidResult);
            try (var contextRun = workingContext == null ? null
                    : workingContext.openRun(threadId, turnId, user.get().id())) {
                RunnableConfig config = RunnableConfig.builder().threadId(threadId)
                        .checkPointId(snapshot.get().config().checkPointId().orElseThrow()).resume().build();
                // Graph 1.1.2.3 要求显式加载所有动态状态键，并为它们设置默认的 REPLACE（替换）策略。
                var result = researchGraph.invokeAndGetOutput(researchGraph.cloneState(snapshot.get().state().data()), config)
                        .orElseThrow(() -> new IllegalStateException("图没有产生输出"));
                return response(result.state().data());
            }
            catch (Exception exception) {
                if (stopped(threadId, turnId)) return stoppedResponse(threadId, turnId, "STOPPED");
                return unavailable(threadId, turnId, "RESUMABLE", "继续执行失败: " + exception.getMessage());
            }
        }
    }

    @Override
    public void destroy() {
        ExecutorService current;
        synchronized (this) { current = background; }
        if (current != null) current.shutdown();
    }

    private synchronized ExecutorService executor() {
        if (background == null) {
            // 守护线程：进程退出时不等待后台研究；中断的轮次可按保存点继续。
            background = Executors.newCachedThreadPool(runnable -> {
                Thread thread = new Thread(runnable, "research-background");
                thread.setDaemon(true);
                return thread;
            });
        }
        return background;
    }

    /** 同时匹配会话、轮次和用户事件，避免误用其他轮的保存点。 */
    private Optional<StateSnapshot> checkpoint(String threadId, ConversationEventStore.StoredEvent user) {
        return researchGraph.getStateHistory(RunnableConfig.builder().threadId(threadId).build()).stream()
                .filter(point -> user.turnId().equals(point.state().value("turn_id", "")))
                .filter(point -> String.valueOf(user.id()).equals(String.valueOf(point.state()
                        .value("current_user_event_id", 0))))
                .filter(point -> threadId.equals(point.state().value("thread_id", "")))
                .findFirst();
    }

    private boolean ended(StateSnapshot point) { return END.equals(point.next()); }

    private boolean stopped(String threadId, String turnId) {
        return stopStore != null && stopStore.requested(threadId, turnId);
    }

    private Map<String, Object> stoppedResponse(String threadId, String turnId, String status) {
        Map<String, Object> result = unavailable(threadId, turnId, status, "本轮研究已停止");
        result.put("execution_status", status);
        result.put("can_resume", false);
        return result;
    }

    private Map<String, Object> completedResponse(StateSnapshot snapshot) {
        Map<String, Object> result = response(snapshot.state().data());
        result.put("resume_status", "COMPLETED");
        result.put("can_resume", false);
        return result;
    }

    private String invalidSavedAnswer(String threadId, ConversationEventStore.StoredEvent user, StateSnapshot point) {
        try {
            if ("entry".equals(point.next())) eventStore.findDirectAnswer(threadId, user.turnId(), user.id());
            if ("final_answer".equals(point.next())) eventStore.findFinalAnswer(threadId, user.turnId(), user.id());
            return null;
        }
        catch (ConversationEventStore.InvalidDirectAnswer | ConversationEventStore.InvalidFinalAnswer exception) {
            return exception.getMessage();
        }
    }

    private Map<String, Object> unavailable(String threadId, String turnId, String status, String error) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("thread_id", threadId);
        result.put("turn_id", turnId);
        result.put("resume_status", status);
        result.put("execution_status", "RUNNING".equals(status) ? "RUNNING" : "FAILED");
        result.put("execution_error", error);
        result.put("answer", "");
        return result;
    }

    private Map<String, Object> response(Map<String, Object> state) {
        String answer = String.valueOf(state.getOrDefault("answer", ""));
        // 只返回本次业务结果；工作上下文与原始事件不在图的响应中。
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("thread_id", state.getOrDefault("thread_id", ""));
        response.put("turn_id", state.getOrDefault("turn_id", ""));
        response.put("route", state.getOrDefault("route", ""));
        response.put("research_mode", state.getOrDefault("research_mode", ""));
        response.put("research_plan_status", state.getOrDefault("research_plan_status", "NOT_PLANNED"));
        response.put("research_goal", state.getOrDefault("research_goal", ""));
        response.put("research_tasks", state.getOrDefault("research_tasks", java.util.List.of()));
        response.put("research_task_status", state.getOrDefault("research_task_status", "NOT_STARTED"));
        response.put("research_tasks_completed", state.getOrDefault("research_tasks_completed", 0));
        response.put("research_tasks_supported", state.getOrDefault("research_tasks_supported", 0));
        response.put("research_tasks_unresolved", state.getOrDefault("research_tasks_unresolved", 0));
        response.put("research_repair_attempts", state.getOrDefault("research_repair_attempts", 0));
        response.put("tool_call_count", state.getOrDefault("tool_call_count", 0));
        response.put("requires_research", state.get("requires_research"));
        response.put("answer", answer);
        response.put("answer_claims", state.getOrDefault("answer_claims", java.util.List.of()));
        response.put("answer_sources", state.getOrDefault("answer_sources", java.util.List.of()));
        response.put("answer_unsupported_claims", state.getOrDefault("answer_unsupported_claims", 0));
        response.put("answer_invalid_citations", state.getOrDefault("answer_invalid_citations", 0));
        // 兼容原字段名：这里只统计词面重合不足的诊断提示，不代表引用被删除或已确认错误。
        response.put("answer_mismatched_citations", state.getOrDefault("answer_mismatched_citations", 0));
        response.put("execution_status", state.getOrDefault("execution_status", "UNKNOWN"));
        response.put("execution_error", state.getOrDefault("execution_error", ""));
        response.put("search_query", state.getOrDefault("search_query", ""));
        response.put("retrieval_hits", state.getOrDefault("retrieval_hits", java.util.List.of()));
        response.put("research_findings", state.getOrDefault("research_findings", java.util.List.of()));
        response.put("supported_findings", state.getOrDefault("supported_findings", java.util.List.of()));
        response.put("unresolved_findings", state.getOrDefault("unresolved_findings", java.util.List.of()));
        response.put("web_answer", state.getOrDefault("web_answer", ""));
        response.put("web_evidence", state.getOrDefault("web_evidence", java.util.List.of()));
        response.put("web_sources", state.getOrDefault("web_sources", java.util.List.of()));
        response.put("web_status", state.getOrDefault("web_status", "NOT_USED"));
        response.put("web_error", state.getOrDefault("web_error", ""));
        return response;
    }

    private String message(RuntimeException exception) {
        return exception.getMessage() == null ? exception.getClass().getSimpleName() : exception.getMessage();
    }
}