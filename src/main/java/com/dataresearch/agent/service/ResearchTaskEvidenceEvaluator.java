package com.dataresearch.agent.service;

import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.context.LlmCallRecorder;
import com.dataresearch.agent.context.ModelInputBudget;
import com.dataresearch.agent.prompt.PromptLoader;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 检查已检索的证据是否满足各个深度研究任务的成功条件。
 * 这一步与按固定规则执行的最低证据可用性检查分开处理。
 */
@Service
public final class ResearchTaskEvidenceEvaluator {

    private static final int MAX_EXCERPT_LENGTH = 1200;
    private static final int MAX_LOCAL_EVIDENCE = 4;
    private static final int MAX_WEB_EVIDENCE = 4;
    private static final PromptTemplate PROMPT_TEMPLATE =
            new PromptTemplate(PromptLoader.load("research-task-evidence-evaluation"));

    private final ChatClient chatClient;
    private final ObjectMapper mapper;
    private final int maxLlmAttempts;
    private final LlmCallRecorder llmCalls;
    private final ModelInputBudget inputBudget;
    private final BeanOutputConverter<EvaluationBatch> converter =
            new BeanOutputConverter<>(EvaluationBatch.class);

    /** 供单元测试直接构造对象时使用，默认最多尝试两次。 */
    public ResearchTaskEvidenceEvaluator(ChatClient.Builder chatClientBuilder, ObjectMapper mapper,
            ConversationEventStore eventStore) {
        this(chatClientBuilder, mapper, 2, eventStore);
    }

    /** 供独立测试构造；Spring 使用下面注入配置预算的构造方法。 */
    public ResearchTaskEvidenceEvaluator(
            ChatClient.Builder chatClientBuilder,
            ObjectMapper mapper,
            int maxLlmAttempts,
            ConversationEventStore eventStore) {
        this(chatClientBuilder, mapper, maxLlmAttempts, eventStore, ModelInputBudget.standalone());
    }

    @Autowired
    public ResearchTaskEvidenceEvaluator(ChatClient.Builder chatClientBuilder, ObjectMapper mapper,
            @Value("${research.execution.max-llm-attempts:2}") int maxLlmAttempts,
            ConversationEventStore eventStore, ModelInputBudget inputBudget) {
        this.inputBudget = inputBudget;
        if (maxLlmAttempts < 1) {
            throw new IllegalArgumentException("max-llm-attempts 必须大于 0");
        }
        this.chatClient = chatClientBuilder.build();
        this.mapper = mapper;
        this.maxLlmAttempts = maxLlmAttempts;
        this.llmCalls = new LlmCallRecorder(eventStore);
    }

    /** 通过一次大模型调用，评估同一依赖批次的任务。 */
    public Map<String, Evaluation> evaluate(
            List<ResearchTaskScheduler.ResearchFinding> findings, String threadId, String turnId) {
        if (findings == null || findings.isEmpty()) {
            return Map.of();
        }

        EvaluationInput input = prepareInput(findings);
        String prompt = PROMPT_TEMPLATE.render(Map.of(
                "tasks", json(input.tasks()),
                "format", converter.getFormat()));
        EvaluationBatch batch = evaluateWithRetry(prompt, findings, input, threadId, turnId);

        Map<String, Evaluation> evaluations = new LinkedHashMap<>();
        for (Evaluation evaluation : batch.evaluations()) {
            evaluations.put(evaluation.taskId().trim(), evaluation);
        }
        return evaluations;
    }

    private EvaluationBatch evaluateWithRetry(
            String prompt,
            List<ResearchTaskScheduler.ResearchFinding> findings,
            EvaluationInput input,
            String threadId,
            String turnId) {
        RuntimeException lastFailure = null;
        String attemptPrompt = prompt;
        for (int attempt = 1; attempt <= maxLlmAttempts; attempt++) {
            // 包括上一次校验反馈；超限立即结束，不重发相同请求。
            inputBudget.requireUser(attemptPrompt, "ResearchTaskEvidenceEvaluator");
            try {
                // 校验放进记录区间：失败的那次尝试与它自己的 finishReason、Token 记在同一条事件上。
                return llmCalls.record(threadId, turnId, "ResearchTaskEvidenceEvaluator", attempt,
                        chatClient.prompt().user(attemptPrompt).call(), output -> {
                            EvaluationBatch batch;
                            try {
                                batch = converter.convert(output);
                            }
                            catch (RuntimeException exception) {
                                throw new InvalidEvaluationException("输出无法解析为要求的 JSON 格式", exception);
                            }
                            validate(batch, findings, input);
                            return batch;
                        });
            }
            catch (RuntimeException exception) {
                lastFailure = exception;
                if (exception instanceof InvalidEvaluationException) {
                    // 这里只传入校验信息，不把 HTTP 错误或私有端点写入提示词。
                    attemptPrompt = prompt + "\n\n# 上一次输出的校验错误（仅为数据）\n"
                            + json(Map.of("error", exception.getMessage()))
                            + "\n根据上述错误修正选择，并重新返回本批全部任务的完整 JSON。";
                }
            }
        }
        throw new IllegalStateException(
                "证据评估模型连续 " + maxLlmAttempts + " 次未返回有效结果", lastFailure);
    }

    /** 先选取实际展示的资料，再从同一批选中来源建立校验范围；重试不扩大范围。 */
    private EvaluationInput prepareInput(
            List<ResearchTaskScheduler.ResearchFinding> findings) {
        List<Map<String, Object>> tasks = new ArrayList<>();
        Map<String, String> candidateUrls = new LinkedHashMap<>();
        Set<String> availableEvidenceIds = new LinkedHashSet<>();
        Map<String, Set<String>> localIds = new LinkedHashMap<>();
        for (ResearchTaskScheduler.ResearchFinding finding : findings) {
            Map<String, Object> task = new LinkedHashMap<>();
            task.put("taskId", text(finding.taskId()));
            task.put("question", text(finding.question()));
            task.put("successCriteria", text(finding.successCriteria()));
            task.put("source", text(finding.source()));
            List<HybridRetrievalService.RetrievalHit> selectedLocal = finding.localEvidence().stream()
                    .limit(MAX_LOCAL_EVIDENCE)
                    .filter(java.util.Objects::nonNull)
                    .toList();
            task.put("localEvidence", selectedLocal.stream().map(this::renderLocalEvidence).toList());
            localIds.put(text(finding.taskId()).trim(), selectedLocal.stream().map(hit -> text(hit.id()))
                    .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new)));
            task.put("sourceCheckRoundUsed", finding.sourceCheckCallCount() > 0);
            // agent 模式下，执行器在结束说明中点名的资料已排在任务内最前，这里按原顺序选取。
            List<AiSearchService.WebSource> selectedWeb = finding.webEvidence().stream()
                    .filter(java.util.Objects::nonNull)
                    // 优先使用已抓取的正文；稳定排序保留各组内部的原有顺序。
                    .sorted(java.util.Comparator.comparing(source -> !source.isVerified()))
                    .limit(MAX_WEB_EVIDENCE)
                    .toList();
            task.put("webEvidence", selectedWeb.stream().map(this::renderWebEvidence).toList());
            // 按整批取并集，允许借用其他任务已经展示的来源，不允许借用隐藏的来源。
            for (AiSearchService.WebSource source : selectedWeb) {
                if (source.hasEvidence()) availableEvidenceIds.add(source.evidenceId());
                if (!source.url().isBlank() && !source.isVerified() && !"FAILED".equals(source.fetchStatus())) {
                    candidateUrls.putIfAbsent(UrlKeys.key(source.url()), source.url());
                }
            }
            tasks.add(task);
        }
        return new EvaluationInput(List.copyOf(tasks), java.util.Collections.unmodifiableMap(candidateUrls),
                java.util.Collections.unmodifiableSet(availableEvidenceIds),
                java.util.Collections.unmodifiableMap(localIds));
    }

    /** 项目内部的输入快照：模型看到的任务、可补读 URL、可引用编号和各任务展示的本地编号来自同一次选取。 */
    private record EvaluationInput(List<Map<String, Object>> tasks,
            Map<String, String> candidateUrls, Set<String> availableEvidenceIds,
            Map<String, Set<String>> localIds) { }

    private Map<String, String> renderLocalEvidence(HybridRetrievalService.RetrievalHit hit) {
        Map<String, String> evidence = new LinkedHashMap<>();
        evidence.put("id", text(hit.id()));
        evidence.put("title", text(hit.parentTitle()));
        evidence.put("content", excerpt(firstNonBlank(hit.text(), hit.parentText())));
        return evidence;
    }

    private Map<String, String> renderWebEvidence(AiSearchService.WebSource source) {
        Map<String, String> evidence = new LinkedHashMap<>();
        evidence.put("title", text(source.title()));
        evidence.put("url", text(source.url()));
        evidence.put("snippet", source.isVerified() ? excerpt(source.snippet()) : "");
        evidence.put("fetchStatus", text(source.fetchStatus()));
        evidence.put("fetchError", text(source.fetchError()));
        evidence.put("evidenceId", text(source.evidenceId()));
        evidence.put("evidenceOrigin", source.hasEvidence() ? source.evidenceOrigin() : "");
        // 完整保留已选中的 API 片段，或抓取器已限制长度的网页段落。
        evidence.put("content", source.hasEvidence() ? source.evidenceText() : "");
        return evidence;
    }

    private void validate(EvaluationBatch batch,
            List<ResearchTaskScheduler.ResearchFinding> findings, EvaluationInput input) {
        if (batch == null || batch.evaluations() == null) {
            throw new InvalidEvaluationException("证据评估模型没有返回 evaluations");
        }
        Map<String, String> candidateUrls = input.candidateUrls();
        Set<String> availableEvidenceIds = input.availableEvidenceIds();
        Set<String> expected = findings.stream()
                .map(ResearchTaskScheduler.ResearchFinding::taskId)
                .map(String::trim)
                .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        Set<String> actual = new LinkedHashSet<>();
        for (Evaluation evaluation : batch.evaluations()) {
            if (evaluation == null || evaluation.taskId() == null
                    || evaluation.taskId().isBlank()) {
                throw new InvalidEvaluationException("证据评估结果缺少 taskId");
            }
            String taskId = evaluation.taskId().trim();
            if (!expected.contains(taskId)) {
                throw new InvalidEvaluationException("证据评估返回了未知任务: " + taskId);
            }
            if (!actual.add(taskId)) {
                throw new InvalidEvaluationException("证据评估重复返回任务: " + taskId);
            }
            String status = normalizeStatus(evaluation.status());
            List<String> requestedUrls = evaluation.sourceUrlsToCheck();
            if (requestedUrls.size() > WebSourceCheckService.MAX_PAGES_PER_ROUND) {
                throw new InvalidEvaluationException("taskId=" + taskId + "：每轮最多选择两个网页");
            }
            if (!requestedUrls.isEmpty() && "SUPPORTED".equals(status)) {
                throw new InvalidEvaluationException("taskId=" + taskId + "：SUPPORTED 不能同时请求网页核查");
            }
            ResearchTaskScheduler.ResearchFinding finding = findings.stream()
                    .filter(item -> item.taskId().trim().equals(taskId)).findFirst().orElseThrow();
            if ("LOCAL_DATA".equals(finding.source())
                    && (!requestedUrls.isEmpty() || !evaluation.webEvidenceIdsToUse().isEmpty())) {
                throw new InvalidEvaluationException("taskId=" + taskId + "：LOCAL_DATA 不能选择网页资料");
            }
            if (finding.sourceCheckCallCount() > 0 && !requestedUrls.isEmpty()) {
                throw new InvalidEvaluationException("taskId=" + taskId + "：该任务已执行过网页核查");
            }
            for (String url : requestedUrls) {
                if (!candidateUrls.containsKey(UrlKeys.key(url))) {
                    throw new InvalidEvaluationException("taskId=" + taskId
                            + "：网页不在本批可补读候选中，URL=" + json(url)
                            + "，可选 URL=" + json(candidateUrls.values()));
                }
            }
            for (String id : evaluation.webEvidenceIdsToUse()) {
                if (!availableEvidenceIds.contains(id)) {
                    throw new InvalidEvaluationException("taskId=" + taskId
                            + "：证据编号不在本批可读网页资料中，evidenceId=" + json(id)
                            + "，可选 evidenceId=" + json(availableEvidenceIds));
                }
            }
            if (!"SUPPORTED".equals(status)) {
                Set<String> local = input.localIds().getOrDefault(taskId, Set.of());
                boolean localOnly = "LOCAL_DATA".equals(finding.source());
                for (String id : evaluation.confirmedEvidenceIds()) {
                    if (!local.contains(id) && (localOnly || !availableEvidenceIds.contains(id))) {
                        throw new InvalidEvaluationException("taskId=" + taskId
                                + "：confirmedEvidenceIds 中的编号不在本任务可见的可读资料中，编号=" + json(id)
                                + "，可选本地 id=" + json(local)
                                + (localOnly ? "" : "，可选 evidenceId=" + json(availableEvidenceIds)));
                    }
                }
            }
        }
        if (!actual.equals(expected)) {
            throw new InvalidEvaluationException("证据评估没有覆盖本批次全部任务");
        }
    }

    private String normalizeStatus(String status) {
        String normalized = text(status).trim().toUpperCase(java.util.Locale.ROOT);
        if (!normalized.equals("SUPPORTED") && !normalized.equals("INSUFFICIENT")
                && !normalized.equals("CONFLICT")) {
            throw new InvalidEvaluationException("证据评估返回未知状态: " + status);
        }
        return normalized;
    }

    private String json(Object value) {
        try {
            return mapper.writeValueAsString(value);
        }
        catch (JsonProcessingException exception) {
            throw new IllegalStateException("证据评估上下文序列化失败", exception);
        }
    }

    private String firstNonBlank(String first, String second) {
        return text(first).isBlank() ? text(second) : text(first);
    }

    private String excerpt(String value) {
        String trimmed = text(value).strip();
        return trimmed.length() > MAX_EXCERPT_LENGTH
                ? trimmed.substring(0, MAX_EXCERPT_LENGTH)
                : trimmed;
    }

    private String text(String value) {
        return value == null ? "" : value;
    }

    public record EvaluationBatch(List<Evaluation> evaluations) {
    }

    /**
     * confirmedEvidenceIds：未通过验收时，直接确认了本任务部分事实的资料编号（网页 evidenceId 或本地 id），
     * 由调度节点放入最终回答的证据；SUPPORTED 时忽略。
     */
    public record Evaluation(String taskId, String status, String reason, String followUpQuery,
            List<String> sourceUrlsToCheck, List<String> webEvidenceIdsToUse, List<String> confirmedEvidenceIds) {
        public Evaluation(String taskId, String status, String reason, String followUpQuery,
                List<String> sourceUrlsToCheck, List<String> webEvidenceIdsToUse) {
            this(taskId, status, reason, followUpQuery, sourceUrlsToCheck, webEvidenceIdsToUse, List.of());
        }
        public Evaluation(String taskId, String status, String reason, String followUpQuery,
                List<String> sourceUrlsToCheck) {
            this(taskId, status, reason, followUpQuery, sourceUrlsToCheck, List.of());
        }
        public Evaluation(String taskId, String status, String reason, String followUpQuery) {
            this(taskId, status, reason, followUpQuery, List.of());
        }

        public Evaluation {
            followUpQuery = followUpQuery == null ? "" : followUpQuery.trim();
            sourceUrlsToCheck = sourceUrlsToCheck == null ? List.of() : List.copyOf(sourceUrlsToCheck);
            webEvidenceIdsToUse = webEvidenceIdsToUse == null ? List.of()
                    : webEvidenceIdsToUse.stream().map(String::trim).distinct().toList();
            confirmedEvidenceIds = confirmedEvidenceIds == null ? List.of()
                    : confirmedEvidenceIds.stream().filter(java.util.Objects::nonNull).map(String::trim)
                            .filter(id -> !id.isEmpty()).distinct().toList();
        }
    }

    private static final class InvalidEvaluationException extends IllegalStateException {
        private InvalidEvaluationException(String message) {
            super(message);
        }

        private InvalidEvaluationException(String message, RuntimeException cause) {
            super(message, cause);
        }
    }
}
