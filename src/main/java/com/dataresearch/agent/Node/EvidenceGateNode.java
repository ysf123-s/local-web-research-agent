package com.dataresearch.agent.Node;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.action.NodeAction;
import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.context.LlmCallRecorder;
import com.dataresearch.agent.context.ModelInputBudget;
import com.dataresearch.agent.service.EvidenceInput;
import com.dataresearch.agent.prompt.PromptLoader;
import com.dataresearch.agent.service.ResearchTaskScheduler;
import com.dataresearch.agent.service.AiSearchService;
import com.dataresearch.agent.service.UrlKeys;
import com.dataresearch.agent.service.WebSourceCheckService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.converter.BeanOutputConverter;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 检查证据；SIMPLE 总共可核查两个网页，DEEP 可对任务依赖执行一轮修复。 */
public final class EvidenceGateNode implements NodeAction {

    private static final PromptTemplate PROMPT_TEMPLATE =
            new PromptTemplate(PromptLoader.load("evidence-gate"));

    private final ChatClient chatClient;
    private final ObjectMapper mapper;
    private final int maxLlmAttempts;
    private final WebSourceCheckService sourceCheckService;
    private final LlmCallRecorder llmCalls;
    private final ModelInputBudget inputBudget;
    private final BeanOutputConverter<EvidenceDecision> converter =
            new BeanOutputConverter<>(EvidenceDecision.class);

    /** 兼容独立构造；研究图显式传入配置的公共预算器。 */
    public EvidenceGateNode(
            ChatClient.Builder chatClientBuilder,
            ObjectMapper mapper,
            int maxLlmAttempts,
            WebSourceCheckService sourceCheckService,
            ConversationEventStore eventStore) {
        this(chatClientBuilder, mapper, maxLlmAttempts, sourceCheckService, eventStore, ModelInputBudget.standalone());
    }

    public EvidenceGateNode(ChatClient.Builder chatClientBuilder, ObjectMapper mapper,
            int maxLlmAttempts, WebSourceCheckService sourceCheckService, ConversationEventStore eventStore,
            ModelInputBudget inputBudget) {
        this.inputBudget = inputBudget;
        if (maxLlmAttempts < 1) {
            throw new IllegalArgumentException("max-llm-attempts 必须大于 0");
        }
        this.chatClient = chatClientBuilder.build();
        this.mapper = mapper;
        this.maxLlmAttempts = maxLlmAttempts;
        this.sourceCheckService = sourceCheckService;
        this.llmCalls = new LlmCallRecorder(eventStore);
    }

    @Override
    public Map<String, Object> apply(OverAllState state) {
        // 路由路线
        String route = String.valueOf(state.value("route", ""));
        String question = String.valueOf(state.value("input", ""));
        // 搜索尝试次数
        String currentQuery = String.valueOf(state.value("web_query", ""));
        // 已执行的网络搜索次数
        int webAttempts = Integer.parseInt(String.valueOf(state.value("web_attempts", 0)));
        // 网络核验轮数
        Object rawSourceCheckAttempts = state.value("source_check_attempts", 0);
        int sourceCheckAttempts = Integer.parseInt(String.valueOf(
                rawSourceCheckAttempts == null ? 0 : rawSourceCheckAttempts));
        // 已经深度抓取并核验过的网页总数
        Object rawSourceCheckCount = state.value("web_source_check_count", 0);
        int sourceCheckCount = Integer.parseInt(String.valueOf(
                rawSourceCheckCount == null ? 0 : rawSourceCheckCount));
        // 当前系统还允许抓几轮网页正文
        int remainingPages = Math.max(0, WebSourceCheckService.MAX_SIMPLE_PAGES - sourceCheckCount);

        boolean deep = "DEEP".equals(state.value("research_mode", "SIMPLE"));
        int repairAttempts = deep
                // DEEP 深度模式下的任务修复轮次
                ? Integer.parseInt(String.valueOf(state.value("research_repair_attempts", 0))) : 0;
        // 把当前资料和剩余核查次数交给模型，判断证据是否足够。
        Map<String, Object> promptValues = Map.ofEntries(
                Map.entry("researchMode", deep ? "DEEP" : "SIMPLE"),
                Map.entry("repairAttempts", repairAttempts),
                Map.entry("question", question),
                Map.entry("route", route),
                Map.entry("searchQuery", String.valueOf(state.value("search_query", ""))),
                Map.entry("webAnswer", String.valueOf(state.value("web_answer", ""))),
                Map.entry("sourceCheckAttempts", sourceCheckAttempts),
                Map.entry("sourceCheckRemainingPages", remainingPages),
                Map.entry("webSearchAttempts", webAttempts),
                Map.entry("webStatus", String.valueOf(state.value("web_status", "NOT_USED"))),
                Map.entry("webError", String.valueOf(state.value("web_error", ""))),
                Map.entry("format", converter.getFormat()));

        EvidenceDecision decision;
        EvidenceInput evidence;
        try {
            evidence = new EvidenceInput(mapper, inputBudget, question,
                    state.value("retrieval_hits", List.of()),       // 向量数据库的文档切片
                    state.value("web_evidence", List.of()),         // 从搜索引擎找的网络材料
                    state.value("supported_findings", List.of()),
                    state.value("unresolved_findings", List.of()),  // （深度模式专用）已证实和未解决的子任务清单。
                    false);
            String prompt = evidence.fit(PROMPT_TEMPLATE, promptValues, inputBudget.promptTokens());
            decision = evaluateWithRetry(prompt,
                    String.valueOf(state.value("thread_id", "")),
                    String.valueOf(state.value("turn_id", "")));
        }
        catch (RuntimeException exception) {
            return Map.of("evidence_status", "UNAVAILABLE", "evidence_gap", message(exception),
                    "evidence_next", "FINAL", "task_repairs", List.of(),
                    "execution_status", "PARTIAL", "execution_error", message(exception));
        }
        String status = normalizeStatus(decision.status());
        String reason = decision.reason() == null ? "" : decision.reason().trim();


        // 防幻觉的，验证LLM返回信息充分时，根据路由判断对应的本地证据，网页数据是否存在，验证失败就改结果
        if ("SUFFICIENT".equals(status) && !evidence.hasReadableEvidence(route)) {
            status = "INSUFFICIENT";
            reason = "LOCAL_DATA".equals(route)
                    ? "本次模型输入未提供带证据编号的可读本地资料"
                    : "本次模型输入未提供带来源链接和证据编号的可读网页资料";
        }
        // 结合证据缺口和次数上限，选择抓页、补查或修复任务。
        String followUpQuery = decision.followUpQuery() == null ? "" : decision.followUpQuery().trim();
        List<AiSearchService.WebSource> candidates = candidateSources(state).stream()
                // visible表示经过fit方法筛选后还保留的url
                .filter(source -> evidence.visibleWebUrls().contains(source.url())).toList();
        List<String> sourceUrls = selectSourceUrls(
                candidates, decision.sourceUrlsToCheck(), status, route, sourceCheckAttempts, remainingPages, deep);
        boolean checkSources = !sourceUrls.isEmpty();

        // 判断是否需要再次调用搜索API
        boolean retry = !deep           // 不能是deep模式
                && !checkSources        // 没有需要网页原文的情况
                && sourceCheckAttempts == 0 // 且是第一次重试
                && shouldRetry(route, webAttempts, currentQuery, status, reason, followUpQuery);

        List<ResearchTaskScheduler.TaskRepair> repairs = List.of();

        // 这是deep模式下的，判断子任务是否要返工的
        if (deep && repairAttempts == 0 && !"SUFFICIENT".equals(status) && !reason.isBlank()) {
            Object raw = state.value("research_findings", List.of());
            if (raw instanceof List<?> values) {
                // 反序列化
                List<ResearchTaskScheduler.ResearchFinding> findings = values.stream()
                        .map(value -> mapper.convertValue(value, ResearchTaskScheduler.ResearchFinding.class))
                        .toList();
                repairs = ResearchTaskScheduler.eligibleRepairs(findings, decision.taskRepairs());
            }
        }

        Map<String, Object> updates = new HashMap<>();
        updates.put("evidence_status", status);             // 对当前证据，LLM对证据的判断结论
        updates.put("evidence_gap", reason);                // 缺少证据的理由
        updates.put("task_repairs", repairs);               // deep模式下的子任务返工清单
        updates.put("source_check_urls", sourceUrls);       // 普通模式下，待深爬的网页 URL 清单
        // 研究图读取 evidence_next 决定下一步；
        // CHECK_SOURCES: 派爬虫取网页正文
        // REPAIR_TASKS:  DEEP模式打回子任务
        // RESEARCH_AGAIN: 拿着新词重新联网搜
        // FINAL: 资料够了/配额用尽，写最终回答
        updates.put("evidence_next", checkSources ? "CHECK_SOURCES"
                : !repairs.isEmpty() ? "REPAIR_TASKS" : retry ? "RESEARCH_AGAIN" : "FINAL");
        if (retry) {
            updates.put("web_query", followUpQuery);
        }
        return updates;
    }

    // 把本地证据和搜索url汇总成一个
    private List<AiSearchService.WebSource> candidateSources(OverAllState state) {
        Map<String, AiSearchService.WebSource> candidates = new LinkedHashMap<>();
        addCandidates(candidates, state.value("web_evidence", List.of()));
        Object rawFindings = state.value("research_findings", List.of());
        if (rawFindings instanceof List<?> findings) {
            for (Object raw : findings) {
                ResearchTaskScheduler.ResearchFinding finding = mapper.convertValue(
                        raw, ResearchTaskScheduler.ResearchFinding.class);
                if (finding != null) {
                    finding.webEvidence()
                            .forEach(source -> candidates.putIfAbsent(UrlKeys.key(source.url()), source));
                }
            }
        }
        return List.copyOf(candidates.values());
    }

    // 将网络上查到的信息，反序列化后保存到map
    private void addCandidates(Map<String, AiSearchService.WebSource> candidates, Object raw) {
        if (raw instanceof List<?> values) {
            for (Object value : values) {
                AiSearchService.WebSource source = mapper.convertValue(value, AiSearchService.WebSource.class);
                if (source != null && !source.url().isBlank())
                    candidates.putIfAbsent(UrlKeys.key(source.url()), source);
            }
        }
    }

    // 在证据不足的情况下，对模型返回的 requested（需要读取完整上下文的url），经过一系类的筛选判断返回符合的
    private List<String> selectSourceUrls(List<AiSearchService.WebSource> candidates,
            List<String> requested, String status, String route, int attempts, int remainingPages, boolean deep) {
        if (deep || attempts >= WebSourceCheckService.MAX_SIMPLE_PAGES || remainingPages == 0
                || "SUFFICIENT".equals(status)
                || !("WEB".equals(route) || "BOTH".equals(route))
                || sourceCheckService == null) {
            return List.of();
        }
        return sourceCheckService.selectCandidates(candidates, requested).stream()
                .limit(remainingPages)
                .map(AiSearchService.WebSource::url).toList();
    }

    private String message(RuntimeException exception) {
        return exception.getMessage() == null ? exception.getClass().getSimpleName() : exception.getMessage();
    }

    private EvidenceDecision evaluateWithRetry(String prompt, String threadId, String turnId) {
        RuntimeException lastFailure = null;
        for (int attempt = 1; attempt <= maxLlmAttempts; attempt++) {
            // 看是否超过token的限制，超过了就直接抛异常了
            inputBudget.requireUser(prompt, "EvidenceGateNode");
            try {
                // 校验放进记录区间：这样失败的那次尝试与它自己的 finishReason、Token 记在同一条事件上。
                return llmCalls.record(threadId, turnId, "EvidenceGateNode", attempt,
                        chatClient.prompt().user(prompt).call(), output -> {
                            EvidenceDecision decision = converter.convert(output);
                            if (decision == null) {
                                throw new IllegalStateException("证据判断模型没有返回结果");
                            }
                            normalizeStatus(decision.status());
                            return decision;
                        });
            }
            catch (RuntimeException exception) {
                lastFailure = exception;
            }
        }
        throw new IllegalStateException(
                "证据判断模型连续 " + maxLlmAttempts + " 次未返回有效结果", lastFailure);
    }

    // 判断是否符合再次调用搜索API的情况
    static boolean shouldRetry(String route, int webAttempts, String currentQuery,
            String status, String reason, String followUpQuery) {
        // 私人本地资料的缺口不能用网页补齐；第二次判断后必须结束。
        return ("WEB".equals(route) || "BOTH".equals(route))
                && webAttempts == 1
                && !"SUFFICIENT".equals(status)
                && !reason.isBlank()
                && !followUpQuery.isBlank()
                && !followUpQuery.equalsIgnoreCase(currentQuery.trim());
    }

    // 验证拿到的status是否符合规范，固定只能返回三个结果
    private String normalizeStatus(String status) {
        if (status == null) {
            throw new IllegalStateException("证据判断模型缺少 status");
        }
        String normalized = status.trim().toUpperCase(Locale.ROOT);
        if (!normalized.equals("SUFFICIENT") && !normalized.equals("INSUFFICIENT")
                && !normalized.equals("CONFLICT")) {
            throw new IllegalStateException("证据判断模型返回未知 status: " + status);
        }
        return normalized;
    }

    /**
     *
     * @param status            //终审判决,只能是这三个固定词之一,SUFFICIENT：证据充分,INSUFFICIENT：证据不足,CONFLICT：证据冲突
     * @param reason            // 缺口与理由
     * @param followUpQuery     // 补查关键词:【普通模式专用】换什么词重搜一次
     * @param taskRepairs       // 【DEEP 深度模式专用】哪个子任务需要返工
     * @param sourceUrlsToCheck // 【普通模式专用】要抓哪几篇网页的完整正文
     */
    public record EvidenceDecision(String status, String reason, String followUpQuery,
            List<ResearchTaskScheduler.TaskRepair> taskRepairs, List<String> sourceUrlsToCheck) {
        public EvidenceDecision {
            taskRepairs = taskRepairs == null ? List.of() : List.copyOf(taskRepairs);
            sourceUrlsToCheck = sourceUrlsToCheck == null ? List.of() : List.copyOf(sourceUrlsToCheck);
        }
    }
}
