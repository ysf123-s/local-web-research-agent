package com.dataresearch.agent.service;

import com.dataresearch.agent.Node.ResearchPlanNode.ResearchTask;
import com.dataresearch.agent.context.ConversationEventStore;
import org.springframework.beans.factory.annotation.Autowired;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 按依赖关系分批执行研究计划：互不依赖的任务并行运行，
 * 有依赖的任务等待全部前置任务结束后再执行。
 */
@Service
public final class ResearchTaskScheduler {

    static final String TOOL_BUDGET_EXHAUSTED = "本轮工具调用预算已用尽";
    static final String MODE_PIPELINE = "pipeline";
    static final String MODE_AGENT = "agent";

    private final HybridRetrievalService retrievalService;
    private final AiSearchService aiSearchService;
    private final ResearchTaskQueryBuilder queryBuilder;
    private final ResearchTaskEvidenceCheck evidenceCheck = new ResearchTaskEvidenceCheck();
    private final ResearchTaskEvidenceEvaluator evidenceEvaluator;
    private final WebSourceCheckService sourceCheckService;
    private final ConversationEventStore eventStore;
    private final ExecutorService executor;
    private final int maxTaskRetries;
    private final int maxToolCalls;
    private final ResearchTaskProgressStore progressStore;
    private final ResearchStopStore stopStore;
    // agent 模式下由模型通过工具调用自主检索；为空时始终使用固定流水线。
    private final TaskAgentLoop taskAgent;
    private final boolean agentMode;

    /** 保留原有构造方法，方便单元测试和简单调用方使用。 */
    public ResearchTaskScheduler(
            HybridRetrievalService retrievalService,
            AiSearchService aiSearchService,
            ResearchTaskQueryBuilder queryBuilder,
            ConversationEventStore eventStore,
            ResearchTaskEvidenceEvaluator evidenceEvaluator,
            int maxConcurrency) {
        this(retrievalService, aiSearchService, queryBuilder, eventStore,
                evidenceEvaluator, maxConcurrency, 1, 12, null);
    }

    public ResearchTaskScheduler(
            HybridRetrievalService retrievalService,
            AiSearchService aiSearchService,
            ResearchTaskQueryBuilder queryBuilder,
            ConversationEventStore eventStore,
            ResearchTaskEvidenceEvaluator evidenceEvaluator,
            int maxConcurrency,
            int maxTaskRetries) {
        this(retrievalService, aiSearchService, queryBuilder, eventStore,
                evidenceEvaluator, maxConcurrency, maxTaskRetries, 12, null);
    }

    public ResearchTaskScheduler(
            HybridRetrievalService retrievalService,
            AiSearchService aiSearchService,
            ResearchTaskQueryBuilder queryBuilder,
            ConversationEventStore eventStore,
            ResearchTaskEvidenceEvaluator evidenceEvaluator,
            int maxConcurrency,
            int maxTaskRetries,
            int maxToolCalls) {
        this(retrievalService, aiSearchService, queryBuilder, eventStore,
                evidenceEvaluator, maxConcurrency, maxTaskRetries, maxToolCalls, null);
    }

    public ResearchTaskScheduler(
            HybridRetrievalService retrievalService,
            AiSearchService aiSearchService,
            ResearchTaskQueryBuilder queryBuilder,
            ConversationEventStore eventStore,
            ResearchTaskEvidenceEvaluator evidenceEvaluator,
            @Value("${research.execution.max-concurrency:3}") int maxConcurrency,
            @Value("${research.execution.max-task-retries:1}") int maxTaskRetries,
            @Value("${research.execution.max-tool-calls:12}") int maxToolCalls,
            WebSourceCheckService sourceCheckService) {
        this(retrievalService, aiSearchService, queryBuilder, eventStore, evidenceEvaluator,
                maxConcurrency, maxTaskRetries, maxToolCalls, sourceCheckService, null);
    }

    public ResearchTaskScheduler(
            HybridRetrievalService retrievalService, AiSearchService aiSearchService,
            ResearchTaskQueryBuilder queryBuilder, ConversationEventStore eventStore,
            ResearchTaskEvidenceEvaluator evidenceEvaluator,
            @Value("${research.execution.max-concurrency:3}") int maxConcurrency,
            @Value("${research.execution.max-task-retries:1}") int maxTaskRetries,
            @Value("${research.execution.max-tool-calls:12}") int maxToolCalls,
            WebSourceCheckService sourceCheckService, ResearchTaskProgressStore progressStore) {
        this(retrievalService, aiSearchService, queryBuilder, eventStore, evidenceEvaluator,
                maxConcurrency, maxTaskRetries, maxToolCalls, sourceCheckService, progressStore, null);
    }

    public ResearchTaskScheduler(
            HybridRetrievalService retrievalService, AiSearchService aiSearchService,
            ResearchTaskQueryBuilder queryBuilder, ConversationEventStore eventStore,
            ResearchTaskEvidenceEvaluator evidenceEvaluator,
            @Value("${research.execution.max-concurrency:3}") int maxConcurrency,
            @Value("${research.execution.max-task-retries:1}") int maxTaskRetries,
            @Value("${research.execution.max-tool-calls:12}") int maxToolCalls,
            WebSourceCheckService sourceCheckService, ResearchTaskProgressStore progressStore,
            ResearchStopStore stopStore) {
        this(retrievalService, aiSearchService, queryBuilder, eventStore, evidenceEvaluator,
                maxConcurrency, maxTaskRetries, maxToolCalls, sourceCheckService, progressStore, stopStore,
                null, MODE_PIPELINE);
    }

    @Autowired
    public ResearchTaskScheduler(
            HybridRetrievalService retrievalService, AiSearchService aiSearchService,
            ResearchTaskQueryBuilder queryBuilder, ConversationEventStore eventStore,
            ResearchTaskEvidenceEvaluator evidenceEvaluator,
            @Value("${research.execution.max-concurrency:3}") int maxConcurrency,
            @Value("${research.execution.max-task-retries:1}") int maxTaskRetries,
            @Value("${research.execution.max-tool-calls:12}") int maxToolCalls,
            WebSourceCheckService sourceCheckService, ResearchTaskProgressStore progressStore,
            ResearchStopStore stopStore, TaskAgentLoop taskAgent,
            @Value("${research.execution.task-mode:pipeline}") String taskMode) {
        String mode = taskMode == null ? "" : taskMode.trim().toLowerCase(java.util.Locale.ROOT);
        if (!MODE_PIPELINE.equals(mode) && !MODE_AGENT.equals(mode)) {
            throw new IllegalArgumentException("task-mode 只能是 pipeline 或 agent: " + taskMode);
        }
        if (MODE_AGENT.equals(mode) && taskAgent == null) {
            throw new IllegalArgumentException("task-mode=agent 需要提供 TaskAgentLoop");
        }
        if (maxConcurrency < 1) {
            throw new IllegalArgumentException("max-concurrency 必须大于 0");
        }
        if (maxTaskRetries < 0 || maxTaskRetries > 1) {
            throw new IllegalArgumentException("max-task-retries 当前必须在 0 到 1 之间");
        }
        if (maxToolCalls < 1) {
            throw new IllegalArgumentException("max-tool-calls 必须大于 0");
        }
        this.retrievalService = retrievalService;
        this.aiSearchService = aiSearchService;
        this.queryBuilder = queryBuilder;
        this.eventStore = eventStore;
        this.evidenceEvaluator = evidenceEvaluator;
        this.sourceCheckService = sourceCheckService;
        this.maxTaskRetries = maxTaskRetries;
        this.maxToolCalls = maxToolCalls;
        this.progressStore = progressStore;
        this.stopStore = stopStore;
        this.taskAgent = taskAgent;
        this.agentMode = MODE_AGENT.equals(mode);
        this.executor = Executors.newFixedThreadPool(maxConcurrency, runnable -> {
            Thread thread = new Thread(runnable, "research-task-worker");
            thread.setDaemon(true);
            return thread;
        });
    }

    /** 复用已保存的任务进度，按依赖关系分批执行，返回每个任务的最终结果。 */
    public List<ResearchFinding> execute(
            List<ResearchTask> tasks,
            String threadId,
            String turnId) {
        checkStop(threadId, turnId);
        validateTasks(tasks);
        // 恢复时先加载已有结果和预算，已完成任务不重新执行。
        var progress = openProgress(threadId, turnId, "INITIAL", tasks, List.of(), List.of());

        // 记录工具的使用次数，上限是12次
        ToolCallBudget toolCallBudget = new ToolCallBudget(progress.toolLimit(), usedCalls(threadId, turnId, 0));

        Map<String, ResearchTask> taskById = new LinkedHashMap<>();
        for (ResearchTask task : tasks) {
            taskById.put(task.id().trim(), task);
        }

        Map<String, ResearchFinding> finished = new LinkedHashMap<>(progress.completed());
        Map<String, ResearchTask> pending = new LinkedHashMap<>(taskById);
        // 把做完的任务中待办清单中剔除
        finished.keySet().forEach(pending::remove);


        while (!pending.isEmpty()) {
            checkStop(threadId, turnId);
            // 挑出前置任务已结束的任务，本批任务可以并行执行。
            List<ResearchTask> ready = pending.values().stream()
                    .filter(task -> dependenciesFinished(task, finished))
                    .toList();
            if (ready.isEmpty()) {
                throw new IllegalStateException("研究任务无法继续，可能存在循环依赖");
            }

            Map<String, String> initialQueries = new java.util.concurrent.ConcurrentHashMap<>(progress.queries());
            // 原始检索结果已经存档的任务不再调用工具，从已有资料继续评估。
            List<ResearchTask> missing = ready.stream()
                    .filter(task -> !progress.raw().containsKey(task.id().trim())).toList();

            // 执行web和rag.就是子任务
            progress.raw().putAll(executeWave(
                    missing, finished, threadId, turnId, initialQueries, toolCallBudget));

            progress.queries().putAll(initialQueries);
            saveProgress(threadId, turnId, "INITIAL", progress);
            checkStop(threadId, turnId);

            // 任务列表
            Map<String, ResearchFinding> waveResults = new LinkedHashMap<>();
            for (ResearchTask task : ready) waveResults.put(task.id().trim(), progress.raw().get(task.id().trim()));
            // 拿到资料后，再判断它们是否满足各任务的成功条件。初审
            Map<String, ResearchTaskEvidenceEvaluator.Evaluation> evaluations =
                    evaluateWave(waveResults.values(), threadId, turnId);
            // 网络爬虫，去搜索网页原文；agent 模式已在工具循环里按需读页，这里只做验收。
            Map<String, ResearchFinding> checkedWave = agentMode ? waveResults : checkSources(
                    waveResults, evaluations, threadId, turnId, toolCallBudget, progress, "INITIAL");

            if (checkedWave != waveResults) {
                // 拿到更新的结果
                waveResults = checkedWave;
                progress.raw().putAll(waveResults);
                saveProgress(threadId, turnId, "INITIAL", progress);
                // 复审
                evaluations = evaluateWave(waveResults.values(), threadId, turnId);
            }
            Map<String, ResearchFinding> assessed = new LinkedHashMap<>();
            for (Map.Entry<String, ResearchFinding> entry : waveResults.entrySet()) {
                assessed.put(entry.getKey(), applyEvaluation(entry.getValue(), evaluations, waveResults.values()));
            }

            Map<String, ResearchTask> retryTasks = new LinkedHashMap<>();
            Map<String, String> retryQueries = new LinkedHashMap<>();
            for (ResearchTask task : ready) {
                String taskId = task.id().trim();
                ResearchTaskEvidenceEvaluator.Evaluation evaluation = evaluations.get(taskId);
                ResearchFinding finding = assessed.get(taskId);
                // agent 模式的换词补查已在循环内完成，不再追加外层重试。
                if (!agentMode && progress.retryLimit() > 0 && !progress.retriesStarted().contains(taskId)
                        && shouldRetry(task, finding, evaluation, initialQueries.get(taskId))) {
                    retryTasks.put(taskId, task);
                    String retryQuery = finding.status().equals("FAILED")
                            || (finding.status().equals("PARTIAL") && evaluation == null)
                            ? initialQueries.get(taskId)
                            : evaluation.followUpQuery().trim();
                    retryQueries.put(taskId, retryQuery);
                    progress.retryBases().put(taskId, finding);
                    progress.retriesStarted().add(taskId);
                }
            }
            // 调用外部工具前先占用本次重试次数，避免中断恢复后又获得一次额外重试。
            saveProgress(threadId, turnId, "INITIAL", progress);
            progress.retryResults().putAll(executeRetryWave(
                    retryTasks.values(), retryQueries, threadId, turnId, toolCallBudget));
            saveProgress(threadId, turnId, "INITIAL", progress);
            Map<String, ResearchFinding> mergedRetries = new LinkedHashMap<>();
            for (ResearchTask task : ready) {
                String id = task.id().trim();
                ResearchFinding retry = progress.retryResults().get(id);
                if (retry != null) {
                    mergedRetries.put(id, mergeFindings(progress.retryBases().get(id), retry));
                }
                else if (progress.retriesStarted().contains(id)) {
                    mergedRetries.put(id, progress.retryBases().get(id));
                }
            }
            Map<String, ResearchTaskEvidenceEvaluator.Evaluation> retryEvaluations =
                    evaluateWave(mergedRetries.values(), threadId, turnId);
            Map<String, ResearchFinding> checkedRetries = checkSources(
                    mergedRetries, retryEvaluations, threadId, turnId, toolCallBudget, progress, "INITIAL");
            if (checkedRetries != mergedRetries) {
                mergedRetries = checkedRetries;
                // 将合并且核查过的结果保存为基础状态，避免恢复重试时丢失网页证据。
                mergedRetries.forEach((id, finding) -> {
                    progress.retryBases().put(id, finding);
                    progress.retryResults().remove(id);
                });
                saveProgress(threadId, turnId, "INITIAL", progress);
                retryEvaluations = evaluateWave(mergedRetries.values(), threadId, turnId);
            }

            for (ResearchTask task : ready) {
                String taskId = task.id().trim();
                ResearchFinding finalFinding = progress.retriesStarted().contains(taskId)
                        ? progress.retryBases().get(taskId) : assessed.get(taskId);
                ResearchFinding merged = mergedRetries.get(taskId);
                if (merged != null) {
                    finalFinding = applyEvaluation(merged, retryEvaluations, mergedRetries.values());
                }
                finalFinding = reconcileCalls(finalFinding, threadId, turnId);
                // 记入本批最终结果，后续任务即可使用这些前置结果。
                finished.put(taskId, finalFinding);
                progress.completed().put(taskId, finalFinding);
                pending.remove(taskId);
            }
            saveProgress(threadId, turnId, "INITIAL", progress);
        }

        return tasks.stream()
                .map(task -> finished.get(task.id().trim()))
                .toList();
    }

    private Map<String, ResearchFinding> executeWave(
            List<ResearchTask> ready,
            Map<String, ResearchFinding> finished,
            String threadId,
            String turnId,
            Map<String, String> queryByTask,
            ToolCallBudget toolCallBudget) {
        return executeWave(ready, finished, threadId, turnId, queryByTask, Map.of(), toolCallBudget);
    }

    private Map<String, ResearchFinding> executeWave(
            List<ResearchTask> ready,
            Map<String, ResearchFinding> finished,
            String threadId,
            String turnId,
            Map<String, String> queryByTask,
            Map<String, String> repairQueries,
            ToolCallBudget toolCallBudget) {
        Map<String, TaskExecution> executions = new LinkedHashMap<>();
        Map<String, ResearchFinding> waveResults = new LinkedHashMap<>();
        for (ResearchTask task : ready) {
            String taskId = task.id().trim();
            if (hasUnusableDependency(task, finished)) {
                // 不合格的跳过
                waveResults.put(taskId, skipped(task));
                continue;
            }
            // 拿到相应的前置任务
            List<ResearchFinding> predecessors = task.dependsOn() == null ? List.of()
                    : task.dependsOn().stream()
                            .map(id -> finished.get(id.trim()))
                            .toList();

            TaskCallCounts callCounts = new TaskCallCounts();

            Future<ResearchFinding> future = executor.submit(() -> {
                checkStop(threadId, turnId);

                String query = repairQueries.get(taskId);
                if (query == null) {
                    query = predecessors.isEmpty()
                            ? task.question()
                            // 调用LLM根据前置任务，重写问题
                            : queryBuilder.build(task, predecessors, threadId, turnId);
                }
                // queryByTask是最终拿去搜索的关键词存档
                queryByTask.put(taskId, query);
                checkStop(threadId, turnId);
                // rag和web
                return agentMode
                        ? taskAgent.run(task, query, threadId, turnId, toolCallBudget, callCounts)
                        : executeTask(task, query, threadId, turnId, toolCallBudget, callCounts);
            });
            executions.put(taskId, new TaskExecution(future, callCounts));
        }
        for (ResearchTask task : ready) {
            String taskId = task.id().trim();
            TaskExecution execution = executions.get(taskId);
            if (execution != null) {
                waveResults.put(taskId, await(task, execution));
            }
        }
        return waveResults;
    }

    private Map<String, ResearchFinding> executeRetryWave(
            java.util.Collection<ResearchTask> retryTasks,
            Map<String, String> retryQueries,
            String threadId,
            String turnId,
            ToolCallBudget toolCallBudget) {
        checkStop(threadId, turnId);
        Map<String, TaskExecution> executions = new LinkedHashMap<>();
        Map<String, ResearchFinding> results = new LinkedHashMap<>();
        for (ResearchTask task : retryTasks) {
            String taskId = task.id().trim();
            String query = retryQueries.get(taskId);
            TaskCallCounts callCounts = new TaskCallCounts();
            Future<ResearchFinding> future = executor.submit(
                    () -> {
                        checkStop(threadId, turnId);
                        return executeTask(task, query, threadId, turnId, toolCallBudget, callCounts);
                    });
            executions.put(taskId, new TaskExecution(future, callCounts));
        }
        for (ResearchTask task : retryTasks) {
            String taskId = task.id().trim();
            results.put(taskId, await(task, executions.get(taskId)));
        }
        return results;
    }

    private ResearchFinding executeTask(
            ResearchTask task,
            String query,
            String threadId,
            String turnId,
            ToolCallBudget toolCallBudget,
            TaskCallCounts callCounts) {
        String source = task.source().trim().toUpperCase(java.util.Locale.ROOT);
        List<HybridRetrievalService.RetrievalHit> localEvidence = List.of();
        AiSearchService.AiSearchResult webResult = new AiSearchService.AiSearchResult("", List.of());
        List<String> errors = new ArrayList<>();
        boolean localSuccess = false;
        boolean localDegraded = false;
        boolean webSuccess = false;
        boolean budgetExceeded = false;

        if (source.equals("LOCAL_DATA") || source.equals("BOTH")) {
            String callId = beginToolCall(toolCallBudget, callCounts, false, threadId, turnId,
                    "local_hybrid_retrieval", task, query);
            if (callId == null) {
                budgetExceeded = true;
                errors.add("LOCAL_DATA: " + TOOL_BUDGET_EXHAUSTED);
            }
            else {
                try {
                    HybridRetrievalService.RetrievalResult result = retrievalService.search(query);
                    localEvidence = result.hits();
                    localSuccess = true;
                    localDegraded = result.degraded();
                    if (localDegraded) {
                        errors.add("LOCAL_DATA: " + result.errorSummary());
                    }
                    eventStore.appendToolResult(threadId, turnId, callId, true, result.toolResult());
                }
                catch (RuntimeException exception) {
                    String message = message(exception);
                    errors.add("LOCAL_DATA: " + message);
                    eventStore.appendToolResult(threadId, turnId, callId, false, Map.of("error", message));
                }
            }
        }

        if (source.equals("WEB") || source.equals("BOTH")) {
            String callId = beginToolCall(toolCallBudget, callCounts, true, threadId, turnId,
                    "ai_web_search", task, query);
            if (callId == null) {
                budgetExceeded = true;
                errors.add("WEB: " + TOOL_BUDGET_EXHAUSTED);
            }
            else {
                try {
                    webResult = aiSearchService.search(query);
                    webSuccess = true;
                    eventStore.appendToolResult(threadId, turnId, callId, true, webResult);
                }
                catch (RuntimeException exception) {
                    String message = message(exception);
                    errors.add("WEB: " + message);
                    eventStore.appendToolResult(threadId, turnId, callId, false, Map.of("error", message));
                }
            }
        }

        boolean anySuccess = localSuccess || webSuccess;
        boolean partial = localDegraded || (source.equals("BOTH")
                && (localSuccess != webSuccess || (budgetExceeded && anySuccess)));
        String status = anySuccess ? partial ? "PARTIAL" : "SUCCEEDED"
                : callCounts.total() == 0 && budgetExceeded ? "SKIPPED" : "FAILED";
        ResearchTaskEvidenceCheck.Assessment assessment =
                evidenceCheck.assess(source, status, localEvidence, webResult.sources());
        return new ResearchFinding(
                task.id().trim(), task.question(), source,
                task.dependsOn() == null ? List.of() : task.dependsOn(),
                task.successCriteria(), status, assessment.status(),
                budgetExceeded && callCounts.total() == 0 ? TOOL_BUDGET_EXHAUSTED : assessment.reason(),
                localEvidence, webResult.answer(), webResult.sources(),
                String.join("; ", errors), callCounts.local(), callCounts.web());
    }

    private String beginToolCall(ToolCallBudget budget, TaskCallCounts callCounts, boolean web,
            String threadId, String turnId, String toolName, ResearchTask task, String query) {
        checkStop(threadId, turnId);
        if (!budget.tryAcquire()) {
            return null;
        }
        String callId = UUID.randomUUID().toString();
        try {
            eventStore.appendToolCall(threadId, turnId, callId, toolName,
                    Map.of("taskId", task.id(), "query", query));
        }
        catch (RuntimeException exception) {
            budget.release();
            throw exception;
        }
        callCounts.record(web);
        return callId;
    }

    private boolean shouldRetry(
            ResearchTask task,
            ResearchFinding finding,
            ResearchTaskEvidenceEvaluator.Evaluation evaluation,
            String initialQuery) {
        if (finding == null
                || finding.status().equals("SKIPPED")) {
            return false;
        }
        String source = task.source().trim().toUpperCase(java.util.Locale.ROOT);
        String originalQuery = initialQuery == null ? "" : initialQuery.trim();
        if (finding.status().equals("FAILED")) {
            return !originalQuery.isBlank();
        }
        if (finding.status().equals("PARTIAL") && source.equals("BOTH")
                && evaluation == null) {
            return !originalQuery.isBlank();
        }
        if (evaluation == null) {
            return false;
        }
        if (!source.equals("WEB") && !source.equals("BOTH")) {
            return false;
        }
        String status = evaluation.status() == null ? ""
                : evaluation.status().trim().toUpperCase(java.util.Locale.ROOT);
        String followUpQuery = evaluation.followUpQuery() == null
                ? "" : evaluation.followUpQuery().trim();
        return !status.equals("SUPPORTED")
                && !followUpQuery.isBlank()
                && !followUpQuery.equalsIgnoreCase(originalQuery);
    }

    private ResearchFinding mergeFindings(ResearchFinding first, ResearchFinding retry) {
        if (first == null) {
            return retry;
        }
        if ("SKIPPED".equals(retry.status())
                && retry.localCallCount() + retry.webCallCount() == 0) {
            return new ResearchFinding(
                    first.taskId(), first.question(), first.source(), first.dependsOn(),
                    first.successCriteria(), first.status(), first.evidenceStatus(), first.evidenceGap(),
                    first.localEvidence(), first.webAnswer(), first.webEvidence(),
                    combineText(first.error(), retry.error(), ""),
                    first.localCallCount(), first.webCallCount(), first.sourceCheckCallCount());
        }
        // 将最新证据放在前面，确保评估器受长度限制的提示词能包含本次修复结果。
        List<HybridRetrievalService.RetrievalHit> localEvidence = distinct(
                retry.localEvidence(), first.localEvidence());
        List<AiSearchService.WebSource> webEvidence = distinct(
                retry.webEvidence(), first.webEvidence());
        String status = combineStatus(first.status(), retry.status());
        ResearchTaskEvidenceCheck.Assessment assessment = evidenceCheck.assess(
                first.source(), status, localEvidence, webEvidence);
        String answer = combineText(first.webAnswer(), retry.webAnswer(), "定向补查结果");
        String error = combineText(first.error(), retry.error(), "");
        return new ResearchFinding(
                first.taskId(), first.question(), first.source(), first.dependsOn(),
                first.successCriteria(), status, assessment.status(), assessment.reason(),
                localEvidence, answer, webEvidence, error,
                first.localCallCount() + retry.localCallCount(),
                first.webCallCount() + retry.webCallCount(),
                first.sourceCheckCallCount() + retry.sourceCheckCallCount());
    }

    private String combineStatus(String first, String second) {
        if ("SUCCEEDED".equals(first) || "SUCCEEDED".equals(second)) {
            return "SUCCEEDED";
        }
        if ("PARTIAL".equals(first) || "PARTIAL".equals(second)) {
            return "PARTIAL";
        }
        return "FAILED";
    }

    private <T> List<T> distinct(List<T> first, List<T> second) {
        LinkedHashSet<T> values = new LinkedHashSet<>();
        if (first != null) {
            values.addAll(first);
        }
        if (second != null) {
            values.addAll(second);
        }
        return List.copyOf(values);
    }

    private String combineText(String first, String second, String secondLabel) {
        String left = first == null ? "" : first.trim();
        String right = second == null ? "" : second.trim();
        if (left.isBlank()) {
            return right;
        }
        if (right.isBlank() || left.equals(right)) {
            return left;
        }
        String label = secondLabel == null || secondLabel.isBlank() ? "补充结果" : secondLabel;
        return left + System.lineSeparator() + System.lineSeparator() + label + ":\n" + right;
    }

    private ResearchFinding await(ResearchTask task, TaskExecution execution) {
        try {
            // 请求失败由供应商或工具报告；这一层不另外设置执行时长截止条件。
            return execution.future().get();
        }
        catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            execution.future().cancel(true);
            return failed(task, "调度线程被中断", execution.callCounts());
        }
        catch (CancellationException exception) {
            return failed(task, "任务执行已取消", execution.callCounts());
        }
        catch (ExecutionException exception) {
            return failed(task, message(exception.getCause()), execution.callCounts());
        }
    }

    // 判断前置任务是否已经完成
    private boolean dependenciesFinished(
            ResearchTask task,
            Map<String, ResearchFinding> finished) {
        return task.dependsOn() == null
                || task.dependsOn().stream().allMatch(dependency -> finished.containsKey(dependency.trim()));
    }

    // 判断前置任务是否合格
    private boolean hasUnusableDependency(
            ResearchTask task,
            Map<String, ResearchFinding> finished) {
        return task.dependsOn() != null && task.dependsOn().stream()
                .map(dependency -> finished.get(dependency.trim()))
                .anyMatch(finding -> finding == null
                        || finding.status().equals("FAILED")
                        || finding.status().equals("SKIPPED")
                        || !"SUPPORTED".equals(finding.evidenceStatus()));
    }

    // 让LLM审查结果
    private Map<String, ResearchTaskEvidenceEvaluator.Evaluation> evaluateWave(
            java.util.Collection<ResearchFinding> waveResults, String threadId, String turnId) {
        checkStop(threadId, turnId);
        List<AiSearchService.WebSource> batchSources = batchWebEvidence(waveResults);
        boolean hasSharedContent = batchSources.stream().anyMatch(AiSearchService.WebSource::hasEvidence);
        boolean hasSharedCandidate = batchSources.stream().anyMatch(source ->
                !source.isVerified() && !"FAILED".equals(source.fetchStatus()) && !source.url().isBlank());
        List<ResearchFinding> candidates = waveResults.stream()
                .filter(finding -> "PRESENT".equals(finding.evidenceStatus())
                        || ("INSUFFICIENT".equals(finding.evidenceStatus())
                        && !"SKIPPED".equals(finding.status())
                        && ("WEB".equals(finding.source()) || "BOTH".equals(finding.source()))
                        && (hasSharedContent || (finding.sourceCheckCallCount() == 0 && hasSharedCandidate))))
                .toList();
        if (candidates.isEmpty()) {
            return Map.of();
        }
        try {
            var result = evidenceEvaluator.evaluate(candidates, threadId, turnId);
            checkStop(threadId, turnId);
            return result;
        }
        catch (RuntimeException exception) {
            checkStop(threadId, turnId);
            Map<String, ResearchTaskEvidenceEvaluator.Evaluation> fallback = new LinkedHashMap<>();
            String reason = "证据语义评估失败，按证据不足处理: " + message(exception);
            for (ResearchFinding finding : candidates) {
                fallback.put(finding.taskId(),
                        new ResearchTaskEvidenceEvaluator.Evaluation(
                                finding.taskId(), "INSUFFICIENT", reason, ""));
            }
            return fallback;
        }
    }

    private List<AiSearchService.WebSource> batchWebEvidence(java.util.Collection<ResearchFinding> findings) {
        return findings.stream().flatMap(finding -> finding.webEvidence().stream())
                .filter(java.util.Objects::nonNull).toList();
    }

    /** 核查本批次选中的候选来源；每个借用证据的任务最多核查一次。 */
    private Map<String, ResearchFinding> checkSources(
            Map<String, ResearchFinding> findings,
            Map<String, ResearchTaskEvidenceEvaluator.Evaluation> evaluations,
            String threadId, String turnId, ToolCallBudget budget,
            ResearchTaskProgressStore.Progress progress, String phase) {
        checkStop(threadId, turnId);
        if (sourceCheckService == null || findings.isEmpty()) return findings;
        Map<String, ResearchFinding> checked = new LinkedHashMap<>(findings);
        List<AiSearchService.WebSource> batchSources = batchWebEvidence(findings.values());
        boolean changed = false;
        for (Map.Entry<String, ResearchFinding> entry : findings.entrySet()) {
            checkStop(threadId, turnId);
            ResearchFinding finding = entry.getValue();
            ResearchTaskEvidenceEvaluator.Evaluation decision = evaluations.get(entry.getKey());
            if (decision == null || decision.sourceUrlsToCheck().isEmpty()
                    || finding.sourceCheckCallCount() > 0
                    || progress.sourceChecksStarted().contains(finding.taskId())
                    || !("WEB".equals(finding.source()) || "BOTH".equals(finding.source()))) {
                continue;
            }
            // 同一个 URL 的正文读取失败时，保留该任务自己的 API 片段。
            List<AiSearchService.WebSource> selectionSources = new ArrayList<>(finding.webEvidence());
            selectionSources.addAll(batchSources);
            List<AiSearchService.WebSource> selected = sourceCheckService.selectCandidates(
                    selectionSources, decision.sourceUrlsToCheck());
            if (selected.isEmpty()) continue;
            progress.sourceChecksStarted().add(finding.taskId());
            saveProgress(threadId, turnId, phase, progress);
            List<AiSearchService.WebSource> sources = new ArrayList<>(finding.webEvidence());
            List<String> checkErrors = new ArrayList<>();
            // 先按预算逐个占用调用次数并记录调用，再并行抓取已占用的页面。
            List<AiSearchService.WebSource> acquired = new ArrayList<>();
            List<String> callIds = new ArrayList<>();
            for (AiSearchService.WebSource candidate : selected) {
                checkStop(threadId, turnId);
                if (!budget.tryAcquire()) break;
                String callId = UUID.randomUUID().toString();
                eventStore.appendToolCall(threadId, turnId, callId, "web_source_check",
                        Map.of("taskId", finding.taskId(), "url", candidate.url()));
                acquired.add(candidate);
                callIds.add(callId);
            }
            int calls = acquired.size();
            List<AiSearchService.WebSource> results;
            try {
                checkStop(threadId, turnId);
                results = sourceCheckService.fetchAll(acquired,
                        pageQuery(finding.question(), progress.queries().get(finding.taskId())));
            }
            catch (RuntimeException exception) {
                checkStop(threadId, turnId);
                String reason = message(exception);
                results = acquired.stream().map(candidate -> candidate.failed(reason)).toList();
            }
            for (int index = 0; index < calls; index++) {
                AiSearchService.WebSource candidate = acquired.get(index);
                AiSearchService.WebSource result = results.get(index);
                eventStore.appendToolResult(threadId, turnId, callIds.get(index), result.isVerified(), result);
                if (!result.isVerified() && !result.fetchError().isBlank()) {
                    checkErrors.add(candidate.url() + ": " + result.fetchError());
                }
                boolean replaced = false;
                for (int i = 0; i < sources.size(); i++) {
                    if (UrlKeys.same(candidate.url(), sources.get(i).url())) {
                        sources.set(i, result);
                        replaced = true;
                        break;
                    }
                }
                if (!replaced) sources.add(result);
            }
            if (calls == 0) continue;
            ResearchTaskEvidenceCheck.Assessment assessment = evidenceCheck.assess(
                    finding.source(), finding.status(), finding.localEvidence(), sources);
            checked.put(entry.getKey(), new ResearchFinding(
                    finding.taskId(), finding.question(), finding.source(), finding.dependsOn(),
                    finding.successCriteria(), finding.status(), assessment.status(), assessment.reason(),
                    finding.localEvidence(), finding.webAnswer(), sources,
                    combineText(finding.error(), String.join("; ", checkErrors), "网页来源核查"),
                    finding.localCallCount(), finding.webCallCount(), finding.sourceCheckCallCount() + calls));
            changed = true;
        }
        return changed ? checked : findings;
    }

    /**
     *
     * @param finding       当前个人的原始材料包
     * @param evaluations   质检评审表（字典）。
     * @param batchFindings 公共资料大合集
     * @return
     */
    private ResearchFinding applyEvaluation(
            ResearchFinding finding,
            Map<String, ResearchTaskEvidenceEvaluator.Evaluation> evaluations,
            java.util.Collection<ResearchFinding> batchFindings) {
        ResearchTaskEvidenceEvaluator.Evaluation evaluation = evaluations.get(finding.taskId());
        if (evaluation != null && !evaluation.webEvidenceIdsToUse().isEmpty()
                && ("WEB".equals(finding.source()) || "BOTH".equals(finding.source()))) {
            List<AiSearchService.WebSource> sources = new ArrayList<>(finding.webEvidence());
            java.util.Set<String> existingIds = sources.stream().map(AiSearchService.WebSource::evidenceId)
                    .collect(java.util.stream.Collectors.toSet());
            java.util.Set<String> requestedIds = new LinkedHashSet<>(evaluation.webEvidenceIdsToUse());
            for (AiSearchService.WebSource source : batchWebEvidence(batchFindings)) {
                if (source.hasEvidence() && requestedIds.contains(source.evidenceId())
                        && existingIds.add(source.evidenceId())) {
                    sources.add(source);
                }
            }
            if (sources.size() != finding.webEvidence().size()) {
                ResearchTaskEvidenceCheck.Assessment assessment = evidenceCheck.assess(
                        finding.source(), finding.status(), finding.localEvidence(), sources);
                finding = new ResearchFinding(finding.taskId(), finding.question(), finding.source(),
                        finding.dependsOn(), finding.successCriteria(), finding.status(), assessment.status(),
                        assessment.reason(), finding.localEvidence(), finding.webAnswer(), sources, finding.error(),
                        finding.localCallCount(), finding.webCallCount(), finding.sourceCheckCallCount());
            }
        }
        if (!"PRESENT".equals(finding.evidenceStatus())) {
            return finding;
        }
        if (evaluation == null) {
            return finding.withEvidenceAssessment(
                    "INSUFFICIENT", "证据语义评估没有覆盖此任务");
        }
        String status = evaluation.status() == null
                ? "INSUFFICIENT"
                : evaluation.status().trim().toUpperCase(java.util.Locale.ROOT);
        if (!status.equals("SUPPORTED") && !status.equals("INSUFFICIENT")
                && !status.equals("CONFLICT")) {
            status = "INSUFFICIENT";
        }
        if ("SUPPORTED".equals(status)
                && ("WEB".equals(finding.source()) || "BOTH".equals(finding.source()))
                && finding.webEvidence().stream().noneMatch(AiSearchService.WebSource::hasEvidence)) {
            return finding.withEvidenceAssessment("INSUFFICIENT",
                    "搜索结果未提供带来源链接的可读内容片段");
        }
        String reason = evaluation.reason() == null || evaluation.reason().isBlank()
                ? "证据评估模型没有说明原因"
                : evaluation.reason().trim();
        if ("SUPPORTED".equals(status)) return finding.withEvidenceAssessment(status, reason);
        // 只保留本任务自己的可读资料；借用其他任务的资料须经 webEvidenceIdsToUse 并入后才算。
        java.util.Set<String> own = new java.util.HashSet<>();
        finding.webEvidence().stream().filter(java.util.Objects::nonNull)
                .filter(AiSearchService.WebSource::hasEvidence).forEach(source -> own.add(source.evidenceId()));
        finding.localEvidence().stream().filter(java.util.Objects::nonNull).forEach(hit -> own.add(hit.id()));
        return finding.withEvidenceAssessment(status, reason,
                evaluation.confirmedEvidenceIds().stream().filter(own::contains).toList());
    }

    // 验证子任务的是否是null，是否符合基本的规范
    private void validateTasks(List<ResearchTask> tasks) {
        if (tasks == null || tasks.isEmpty()) {
            throw new IllegalArgumentException("研究计划没有可执行任务");
        }
        Map<String, ResearchTask> ids = new LinkedHashMap<>();
        for (ResearchTask task : tasks) {
            if (task == null || task.id() == null || task.id().isBlank()
                    || task.question() == null || task.question().isBlank()
                    || task.source() == null || task.source().isBlank()) {
                throw new IllegalArgumentException("研究任务缺少 id、question 或 source");
            }
            if (ids.put(task.id().trim(), task) != null) {
                throw new IllegalArgumentException("研究计划包含重复任务 id: " + task.id());
            }
        }
        for (ResearchTask task : tasks) {
            if (task.dependsOn() != null) {
                for (String dependency : task.dependsOn()) {
                    if (dependency == null || !ids.containsKey(dependency.trim())) {
                        throw new IllegalArgumentException(
                                "研究任务 " + task.id() + " 依赖了不存在的任务: " + dependency);
                    }
                }
            }
        }
    }

    private ResearchFinding skipped(ResearchTask task) {
        return new ResearchFinding(
                task.id().trim(), task.question(), task.source(),
                task.dependsOn() == null ? List.of() : task.dependsOn(),
                task.successCriteria(), "SKIPPED", "NOT_EVALUATED", "前置任务失败或缺少可用证据，未执行",
                List.of(), "", List.of(), "", 0, 0);
    }

    private ResearchFinding failed(ResearchTask task, String error, TaskCallCounts callCounts) {
        return new ResearchFinding(
                task.id().trim(), task.question(), task.source(),
                task.dependsOn() == null ? List.of() : task.dependsOn(),
                task.successCriteria(), "FAILED", "NOT_EVALUATED", "检索任务未成功执行",
                List.of(), "", List.of(), error, callCounts.local(), callCounts.web());
    }

    private record TaskExecution(Future<ResearchFinding> future, TaskCallCounts callCounts) {
    }

    static final class TaskCallCounts {
        private final AtomicInteger local = new AtomicInteger();
        private final AtomicInteger web = new AtomicInteger();

        void record(boolean webCall) {
            (webCall ? web : local).incrementAndGet();
        }

        int local() {
            return local.get();
        }

        int web() {
            return web.get();
        }

        int total() {
            return local() + web();
        }
    }

    static final class ToolCallBudget {
        private final int maximum;
        private final AtomicInteger used;

        ToolCallBudget(int maximum, int alreadyUsed) {
            this.maximum = maximum;
            this.used = new AtomicInteger(Math.max(0, alreadyUsed));
        }

        boolean tryAcquire() {
            while (true) {
                int current = used.get();
                if (current >= maximum) {
                    return false;
                }
                if (used.compareAndSet(current, current + 1)) {
                    return true;
                }
            }
        }

        void release() {
            used.updateAndGet(value -> Math.max(0, value - 1));
        }

        int remaining() {
            return Math.max(0, maximum - used.get());
        }
    }

    private String message(Throwable throwable) {
        if (throwable == null) {
            return "未知错误";
        }
        return throwable.getMessage() == null || throwable.getMessage().isBlank()
                ? throwable.getClass().getSimpleName()
                : throwable.getMessage();
    }

    @PreDestroy
    void shutdown() {
        // 执行器关闭后，队列中的任务不会再启动，因此需显式解除等待这些任务的阻塞。
        for (Runnable task : executor.shutdownNow()) {
            if (task instanceof Future<?> future) {
                future.cancel(true);
            }
        }
    }

    /** 对选中的任务执行一轮修复，再按依赖顺序继续执行被阻塞的后续任务。 */
    public List<ResearchFinding> repair(List<ResearchTask> tasks, List<ResearchFinding> previous,
            List<TaskRepair> requests, String threadId, String turnId) {
        checkStop(threadId, turnId);
        validateTasks(tasks);
        List<TaskRepair> repairs = eligibleRepairs(previous, requests);
        if (repairs.isEmpty()) {
            return List.copyOf(previous);
        }
        int previousToolCalls = previous.stream()
                .mapToInt(finding -> finding.localCallCount() + finding.webCallCount()
                        + finding.sourceCheckCallCount())
                .sum();
        var progress = openProgress(threadId, turnId, "REPAIR", tasks, previous, repairs);
        ToolCallBudget toolCallBudget = new ToolCallBudget(progress.toolLimit(),
                usedCalls(threadId, turnId, previousToolCalls));
        Map<String, ResearchFinding> finished = new LinkedHashMap<>();
        previous.forEach(finding -> finished.put(finding.taskId(), finding));
        for (ResearchTask task : tasks) {
            if (!finished.containsKey(task.id().trim())) {
                throw new IllegalArgumentException("修复缺少原任务结果: " + task.id());
            }
        }
        Map<String, String> repairQueries = new LinkedHashMap<>();
        repairs.forEach(repair -> repairQueries.put(repair.taskId(), repair.query()));
        LinkedHashSet<String> affected = new LinkedHashSet<>(repairQueries.keySet());
        boolean changed;
        do {
            changed = false;
            for (ResearchTask task : tasks) {
                if ("SKIPPED".equals(finished.get(task.id().trim()).status())
                        && task.dependsOn() != null
                        && task.dependsOn().stream().anyMatch(id -> affected.contains(id.trim()))) {
                    changed |= affected.add(task.id().trim());
                }
            }
        } while (changed);

        Map<String, ResearchTask> pending = new LinkedHashMap<>();
        for (ResearchTask task : tasks) {
            if (affected.contains(task.id().trim())) {
                pending.put(task.id().trim(), task);
                finished.remove(task.id().trim());
            }
        }
        Map<String, ResearchFinding> previousById = new LinkedHashMap<>();
        previous.forEach(finding -> previousById.put(finding.taskId(), finding));
        finished.putAll(progress.completed());
        progress.completed().keySet().forEach(pending::remove);
        while (!pending.isEmpty()) {
            checkStop(threadId, turnId);
            List<ResearchTask> ready = pending.values().stream()
                    .filter(task -> dependenciesFinished(task, finished)).toList();
            if (ready.isEmpty()) {
                throw new IllegalStateException("修复任务存在无法满足的依赖");
            }
            List<ResearchTask> missing = ready.stream()
                    .filter(task -> !progress.raw().containsKey(task.id().trim())).toList();
            Map<String, ResearchFinding> fresh = executeWave(missing, finished, threadId, turnId,
                    new java.util.concurrent.ConcurrentHashMap<>(), repairQueries, toolCallBudget);
            for (String taskId : repairQueries.keySet()) {
                if (fresh.containsKey(taskId)) {
                    fresh.put(taskId, mergeFindings(previousById.get(taskId), fresh.get(taskId)));
                }
            }
            progress.raw().putAll(fresh);
            saveProgress(threadId, turnId, "REPAIR", progress);
            checkStop(threadId, turnId);
            Map<String, ResearchFinding> results = new LinkedHashMap<>();
            for (ResearchTask task : ready) results.put(task.id().trim(), progress.raw().get(task.id().trim()));
            Map<String, ResearchTaskEvidenceEvaluator.Evaluation> evaluations =
                    evaluateWave(results.values(), threadId, turnId);
            Map<String, ResearchFinding> checkedResults = agentMode ? results : checkSources(
                    results, evaluations, threadId, turnId, toolCallBudget, progress, "REPAIR");
            if (checkedResults != results) {
                results = checkedResults;
                progress.raw().putAll(results);
                saveProgress(threadId, turnId, "REPAIR", progress);
                evaluations = evaluateWave(results.values(), threadId, turnId);
            }
            for (ResearchTask task : ready) {
                String taskId = task.id().trim();
                ResearchFinding finding = reconcileCalls(
                        applyEvaluation(results.get(taskId), evaluations, results.values()), threadId, turnId);
                finished.put(taskId, finding);
                progress.completed().put(taskId, finding);
                pending.remove(taskId);
            }
            saveProgress(threadId, turnId, "REPAIR", progress);
        }
        // 修复过程中不做内部重试；每个受影响的任务在这里最多执行一次。
        return tasks.stream().map(task -> finished.get(task.id().trim())).toList();
    }

    // 读存档
    private ResearchTaskProgressStore.Progress openProgress(String threadId, String turnId, String phase,
            List<ResearchTask> tasks, List<ResearchFinding> previous, List<TaskRepair> repairs) {
        if (progressStore == null) {
            return ResearchTaskProgressStore.Progress.empty(tasks, previous, repairs, maxToolCalls, maxTaskRetries);
        }
        var limits = "REPAIR".equals(phase) ? progressStore.initialLimits(threadId, turnId)
                .orElse(new ResearchTaskProgressStore.Limits(maxToolCalls, maxTaskRetries))
                : new ResearchTaskProgressStore.Limits(maxToolCalls, maxTaskRetries);
        return progressStore.open(threadId, turnId, phase, tasks, previous, repairs, limits.tool(), limits.retry());
    }

    private void saveProgress(String threadId, String turnId, String phase,
            ResearchTaskProgressStore.Progress progress) {
        if (progressStore != null) progressStore.save(threadId, turnId, phase, progress);
    }

    private void checkStop(String threadId, String turnId) {
        if (stopStore != null) stopStore.check(threadId, turnId);
    }

    /**
     * 读网页正文时用来挑段落的查询：子任务问题加上实际检索词。
     * 依赖任务的问题常写成“该版本”，具体版本号只在按前置结果改写后的检索词里。
     */
    static String pageQuery(String question, String searchQuery) {
        String base = question == null ? "" : question.strip();
        String extra = searchQuery == null ? "" : searchQuery.strip();
        return extra.isEmpty() || base.contains(extra) ? base : (base + " " + extra).strip();
    }

    private int usedCalls(String threadId, String turnId, int fallback) {
        return progressStore == null ? fallback : Math.max(fallback, progressStore.calls(threadId, turnId).total());
    }

    private ResearchFinding reconcileCalls(ResearchFinding finding, String threadId, String turnId) {
        if (progressStore == null) return finding;
        var calls = progressStore.calls(threadId, turnId).tasks().get(finding.taskId());
        if (calls == null) return finding;
        return finding.withCallCounts(calls.local(), calls.web(), calls.pages());
    }

    // 判断返工申请的条件的真实性，返回的是有问题的子任务
    public static List<TaskRepair> eligibleRepairs(List<ResearchFinding> findings, List<TaskRepair> requests) {
        if (findings == null || requests == null) {
            return List.of();
        }
        Map<String, ResearchFinding> byId = new LinkedHashMap<>();
        findings.forEach(finding -> byId.put(finding.taskId(), finding));
        Map<String, TaskRepair> selected = new LinkedHashMap<>();
        for (TaskRepair request : requests) {
            if (request == null || request.taskId() == null || request.query() == null
                    || request.query().isBlank()) {
                continue;
            }
            String id = request.taskId().trim();
            ResearchFinding finding = byId.get(id);
            if (finding == null || "SUPPORTED".equals(finding.evidenceStatus())
                    || "SKIPPED".equals(finding.status())
                    || request.query().trim().equalsIgnoreCase(finding.question().trim())) {
                continue;
            }
            // 判断当前子任务的前置任务是否完成
            boolean ready = finding.dependsOn().stream().allMatch(dependency -> {
                ResearchFinding predecessor = byId.get(dependency.trim());
                return predecessor != null && "SUPPORTED".equals(predecessor.evidenceStatus())
                        && !"FAILED".equals(predecessor.status()) && !"SKIPPED".equals(predecessor.status());
            });
            if (ready) {
                // 前置任务已完成时，批准返工
                selected.putIfAbsent(id, new TaskRepair(id, request.query().trim()));
            }
        }
        return List.copyOf(selected.values());
    }

    public record TaskRepair(String taskId, String query) {
    }

    public record ResearchFinding(
            String taskId,                      // 子任务编号
            String question,                    // 本任务要调研的子问题
            String source,                      // 允许的数据来源路线 "WEB" / "LOCAL_DATA" / "BOTH"
            List<String> dependsOn,             // 前置依赖的任务 ID 列表
            String successCriteria,             // 验收标准 / 完成指标
            String status,                      // 工具执行状态 "SUCCEEDED" "FAILED" "SKIPPED"
            String evidenceStatus,              // 证据质量验收状态 "SUPPORTED"（证实及格） "INSUFFICIENT"（不足）"CONFLICT"（证据冲突
            String evidenceGap,                 // 缺口理由 / 没能证实的细节
            List<HybridRetrievalService.RetrievalHit> localEvidence,    // 报错日志
            String webAnswer,                                           // 搜索引擎生成的总结
            List<AiSearchService.WebSource> webEvidence,                // 搜集到的所有网页列表
            String error,                                   // 报错日志
            int localCallCount,                             // 本地检索调用次数
            int webCallCount,                               // 联网搜索调用次数
            int sourceCheckCallCount,                       // 网页正文深度爬取次数
            // 未通过验收时，验收确认了部分事实的资料编号；这些资料进入最终回答，缺口仍作为未解决项。
            List<String> confirmedEvidenceIds) {

        public ResearchFinding(
                String taskId, String question, String source, List<String> dependsOn,
                String successCriteria, String status, String evidenceStatus, String evidenceGap,
                List<HybridRetrievalService.RetrievalHit> localEvidence, String webAnswer,
                List<AiSearchService.WebSource> webEvidence, String error,
                int localCallCount, int webCallCount, int sourceCheckCallCount) {
            this(taskId, question, source, dependsOn, successCriteria, status, evidenceStatus,
                    evidenceGap, localEvidence, webAnswer, webEvidence, error,
                    localCallCount, webCallCount, sourceCheckCallCount, List.of());
        }

        public ResearchFinding(
                String taskId, String question, String source, List<String> dependsOn,
                String successCriteria, String status, String evidenceStatus, String evidenceGap,
                List<HybridRetrievalService.RetrievalHit> localEvidence, String webAnswer,
                List<AiSearchService.WebSource> webEvidence, String error,
                int localCallCount, int webCallCount) {
            this(taskId, question, source, dependsOn, successCriteria, status, evidenceStatus,
                    evidenceGap, localEvidence, webAnswer, webEvidence, error,
                    localCallCount, webCallCount, 0);
        }

        public ResearchFinding(
                String taskId,
                String question,
                String source,
                List<String> dependsOn,
                String successCriteria,
                String status,
                String evidenceStatus,
                String evidenceGap,
                List<HybridRetrievalService.RetrievalHit> localEvidence,
                String webAnswer,
                List<AiSearchService.WebSource> webEvidence,
                String error) {
            this(taskId, question, source, dependsOn, successCriteria, status, evidenceStatus,
                    evidenceGap, localEvidence, webAnswer, webEvidence, error,
                    inferredCallCount(source, status, false), inferredCallCount(source, status, true), 0);
        }

        public ResearchFinding {
            dependsOn = dependsOn == null ? List.of() : List.copyOf(dependsOn);
            localEvidence = localEvidence == null ? List.of() : List.copyOf(localEvidence);
            webAnswer = webAnswer == null ? "" : webAnswer;
            webEvidence = webEvidence == null ? List.of() : List.copyOf(webEvidence);
            evidenceStatus = evidenceStatus == null ? "NOT_EVALUATED" : evidenceStatus;
            evidenceGap = evidenceGap == null ? "" : evidenceGap;
            error = error == null ? "" : error;
            localCallCount = Math.max(0, localCallCount);
            webCallCount = Math.max(0, webCallCount);
            sourceCheckCallCount = Math.max(0, sourceCheckCallCount);
            // 旧保存点没有这个字段，按空处理。
            confirmedEvidenceIds = confirmedEvidenceIds == null ? List.of()
                    : confirmedEvidenceIds.stream().filter(java.util.Objects::nonNull).distinct().toList();
        }

        public ResearchFinding withEvidenceAssessment(String status, String reason) {
            return withEvidenceAssessment(status, reason, List.of());
        }

        /** 只改调用计数，验收结果（含 confirmedEvidenceIds）原样保留；验收之后重建记录必须走这里。 */
        public ResearchFinding withCallCounts(int local, int web, int pages) {
            return new ResearchFinding(
                    taskId, question, source, dependsOn, successCriteria,
                    status, evidenceStatus, evidenceGap, localEvidence, webAnswer, webEvidence, error,
                    local, web, pages, confirmedEvidenceIds);
        }

        public ResearchFinding withEvidenceAssessment(String status, String reason, List<String> confirmedIds) {
            return new ResearchFinding(
                    taskId, question, source, dependsOn, successCriteria,
                    this.status, status, reason, localEvidence, webAnswer, webEvidence, error,
                    localCallCount, webCallCount, sourceCheckCallCount, confirmedIds);
        }

        private static int inferredCallCount(String source, String status, boolean web) {
            if (source == null || status == null || "SKIPPED".equals(status)
                    || "FAILED".equals(status)) {
                return 0;
            }
            String normalized = source.trim().toUpperCase(java.util.Locale.ROOT);
            return (web && ("WEB".equals(normalized) || "BOTH".equals(normalized)))
                    || (!web && ("LOCAL_DATA".equals(normalized) || "BOTH".equals(normalized)))
                    ? 1 : 0;
        }
    }
}
