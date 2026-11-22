package com.dataresearch.agent.service;

import com.dataresearch.agent.Node.ResearchPlanNode.ResearchTask;
import com.dataresearch.agent.context.ConversationEventStore;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 一个子任务专用的工具集合，模型通过 Function Calling 调用这里的方法。
 * 每次调用先检查停止标记、再占用本轮共享的工具额度，并沿用固定流水线的工具名写入调用事件，
 * 因此额度统计、恢复核对和历史上下文都不需要区分两种模式。
 * 实例只在执行该任务的线程里使用，工具按模型返回的顺序依次执行。
 */
public final class TaskToolbox {

    static final String SEARCH_WEB = "search_web";
    static final String READ_PAGE = "read_page";
    static final String SEARCH_LOCAL = "search_local";
    static final String READ_SKILL = "read_skill";
    static final String TRIGGER_MODEL = "model";
    static final String TRIGGER_REQUIRED = "required_channel";

    private static final int FRAGMENT_CHARS = 600;
    private static final int PAGE_CHARS = WebPageFetcher.MAX_EVIDENCE_CHARS;

    private enum Channel { LOCAL, WEB, PAGE }

    private final ResearchTask task;
    private final String taskId;
    private final String source;
    private final String threadId;
    private final String turnId;
    private final HybridRetrievalService retrievalService;
    private final AiSearchService aiSearchService;
    private final WebSourceCheckService sourceCheckService;
    private final ConversationEventStore eventStore;
    private final ResearchStopStore stopStore;
    private final ResearchTaskScheduler.ToolCallBudget budget;
    private final ResearchTaskScheduler.TaskCallCounts callCounts;
    private final int maxPages;
    private final SkillRegistry skills;
    // 读正文时挑段落用的查询：子任务问题加上按前置结果改写的检索词（含具体版本号等）。
    private final String pageQuery;
    // 模型最近一次自己写的检索词，通常带着它当前要找的具体版本号、日期。
    private String lastWebQuery = "";
    private final Set<String> loadedSkills = new LinkedHashSet<>();
    private final ResearchTaskEvidenceCheck evidenceCheck = new ResearchTaskEvidenceCheck();

    private final Map<String, HybridRetrievalService.RetrievalHit> localHits = new LinkedHashMap<>();
    // 按规范化 URL 保存；补读成功后用正文版本替换搜索片段版本。
    private final Map<String, AiSearchService.WebSource> webSources = new LinkedHashMap<>();
    private final List<String> webAnswers = new ArrayList<>();
    private final List<String> errors = new ArrayList<>();
    private boolean localSuccess;
    private boolean localDegraded;
    private boolean webSuccess;
    private boolean budgetExhausted;
    private int pages;

    TaskToolbox(ResearchTask task, String source, String threadId, String turnId,
            HybridRetrievalService retrievalService, AiSearchService aiSearchService,
            WebSourceCheckService sourceCheckService, ConversationEventStore eventStore, ResearchStopStore stopStore,
            ResearchTaskScheduler.ToolCallBudget budget, ResearchTaskScheduler.TaskCallCounts callCounts,
            int maxPages, SkillRegistry skills, String queryHint) {
        this.task = task;
        this.pageQuery = ResearchTaskScheduler.pageQuery(task.question(), queryHint);
        this.taskId = task.id().trim();
        this.source = source;
        this.threadId = threadId;
        this.turnId = turnId;
        this.retrievalService = retrievalService;
        this.aiSearchService = aiSearchService;
        this.sourceCheckService = sourceCheckService;
        this.eventStore = eventStore;
        this.stopStore = stopStore;
        this.budget = budget;
        this.callCounts = callCounts;
        this.maxPages = maxPages;
        this.skills = skills;
    }

    @Tool(name = SEARCH_WEB, description = "搜索公开网页。返回带 evidenceId 的结果片段，片段本身可以作为证据。")
    public Map<String, Object> searchWeb(
            @ToolParam(description = "针对当前缺口的一条简洁检索词") String query) {
        return searchWeb(query, TRIGGER_MODEL);
    }

    @Tool(name = READ_PAGE, description = "读取 search_web 结果中出现过的网址正文，返回与子问题最相关的段落。")
    public Map<String, Object> readPage(
            @ToolParam(description = "search_web 结果中的 url，原样照抄") String url) {
        if (pages >= maxPages) return reply("LIMIT", "本任务读页次数已用完", List.of());
        String key = url == null ? "" : UrlKeys.key(url.trim());
        AiSearchService.WebSource candidate = webSources.get(key);
        if (candidate == null) {
            return reply("REJECTED", "只能读取本任务 search_web 结果中出现过的网址", List.of());
        }
        if (candidate.isVerified()) return reply("OK", "该网址正文已读取", List.of(view(candidate)));
        if ("FAILED".equals(candidate.fetchStatus())) {
            return reply("REJECTED", "该网址读取已失败，不再重试", List.of());
        }
        String callId = begin("web_source_check", Channel.PAGE, arguments("url", candidate.url(), TRIGGER_MODEL));
        if (callId == null) return budgetReply();
        pages++;
        AiSearchService.WebSource result;
        try {
            // fetchAll 带整体截止时间，防止 DNS 等不受套接字超时约束的等待拖住整个任务。
            result = sourceCheckService.fetchAll(List.of(candidate),
                    ResearchTaskScheduler.pageQuery(pageQuery, lastWebQuery)).get(0);
        }
        catch (RuntimeException exception) {
            result = candidate.failed(message(exception));
        }
        eventStore.appendToolResult(threadId, turnId, callId, result.isVerified(), result);
        webSources.put(key, result);
        if (!result.isVerified()) {
            errors.add("网页正文读取 " + candidate.url() + ": " + result.fetchError());
            return reply("FAILED", result.fetchError(), List.of());
        }
        return reply("OK", "", List.of(view(result)));
    }

    @Tool(name = SEARCH_LOCAL, description = "检索用户本地资料（向量与关键词混合检索），返回带 id 的片段。")
    public Map<String, Object> searchLocal(
            @ToolParam(description = "针对当前缺口的一条简洁检索词") String query) {
        return searchLocal(query, TRIGGER_MODEL);
    }

    @Tool(name = READ_SKILL, description = "读取一个研究技巧的完整说明。只在当前子任务需要该技巧时调用。")
    public Map<String, Object> readSkill(
            @ToolParam(description = "技巧名称，从可用技巧列表中照抄") String name) {
        if (stopStore != null) stopStore.check(threadId, turnId);
        var skill = skills == null ? java.util.Optional.<SkillRegistry.Skill>empty() : skills.find(name);
        if (skill.isEmpty()) return reply("REJECTED", "没有这个技巧，请从可用技巧列表中选择", List.of());
        if (!loadedSkills.add(skill.get().name())) {
            return reply("OK", "该技巧已读取过，请按之前的说明执行", List.of());
        }
        // 技巧是随程序发布的静态说明，不访问外部服务，不占用工具额度；仍写入事件便于追踪模型何时加载了哪个技巧。
        String callId = UUID.randomUUID().toString();
        Map<String, Object> arguments = arguments("name", skill.get().name(), TRIGGER_MODEL);
        eventStore.appendToolCall(threadId, turnId, callId, READ_SKILL, arguments);
        eventStore.appendToolResult(threadId, turnId, callId, true,
                Map.of("name", skill.get().name(), "chars", skill.get().body().length()));
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("name", skill.get().name());
        content.put("instructions", skill.get().body());
        return reply("OK", "", List.of(content));
    }

    /** 模型可用的工具；只暴露当前任务来源允许的检索通道。 */
    List<ToolCallback> callbacks() {
        Set<String> allowed = allowedTools();
        return Arrays.stream(ToolCallbacks.from(this))
                .filter(callback -> allowed.contains(callback.getToolDefinition().name()))
                .toList();
    }

    Set<String> allowedTools() {
        Set<String> allowed = new LinkedHashSet<>(switch (source) {
            case "LOCAL_DATA" -> List.of(SEARCH_LOCAL);
            case "WEB" -> List.of(SEARCH_WEB, READ_PAGE);
            case "BOTH" -> List.of(SEARCH_LOCAL, SEARCH_WEB, READ_PAGE);
            default -> throw new IllegalArgumentException("未知研究来源: " + source);
        });
        if (skills != null && !skills.isEmpty()) allowed.add(READ_SKILL);
        return allowed;
    }

    Set<String> loadedSkills() {
        return Set.copyOf(loadedSkills);
    }

    /**
     * 模型结束后的确定性兜底：路线要求的通道一次都没调用时，用建议检索词补一次。
     * 这样 BOTH 任务不会因为模型只查了网页就缺少本地资料。
     */
    void ensureRequiredChannels(String query) {
        if (needsLocal() && callCounts.local() == 0 && !budgetExhausted) searchLocal(query, TRIGGER_REQUIRED);
        if (needsWeb() && callCounts.web() == 0 && !budgetExhausted) searchWeb(query, TRIGGER_REQUIRED);
    }

    void recordError(String error) {
        if (error != null && !error.isBlank()) errors.add(error);
    }

    boolean budgetExhausted() {
        return budgetExhausted;
    }

    /** 结束说明里点名的证据（网页 evidenceId、本地 id）排到最前，其余保持原有顺序。 */
    void prioritize(String closingNote) {
        if (closingNote == null || closingNote.isBlank()) return;
        moveToFront(webSources, source -> !source.evidenceId().isBlank() && closingNote.contains(source.evidenceId()));
        moveToFront(localHits, hit -> hit.id() != null && !hit.id().isBlank() && closingNote.contains(hit.id()));
    }

    private static <V> void moveToFront(Map<String, V> values, java.util.function.Predicate<V> named) {
        List<Map.Entry<String, V>> entries = values.entrySet().stream()
                .map(entry -> Map.entry(entry.getKey(), entry.getValue())).toList();
        values.clear();
        entries.stream().filter(entry -> named.test(entry.getValue()))
                .forEach(entry -> values.put(entry.getKey(), entry.getValue()));
        entries.stream().filter(entry -> !named.test(entry.getValue()))
                .forEach(entry -> values.put(entry.getKey(), entry.getValue()));
    }

    /** 与固定流水线 executeTask 相同的状态口径，后续验收逻辑不需要区分模式。 */
    ResearchTaskScheduler.ResearchFinding finding() {
        boolean anySuccess = localSuccess || webSuccess;
        boolean partial = localDegraded || ("BOTH".equals(source)
                && (localSuccess != webSuccess || (budgetExhausted && anySuccess)));
        String status = anySuccess ? partial ? "PARTIAL" : "SUCCEEDED"
                : callCounts.total() == 0 && budgetExhausted ? "SKIPPED" : "FAILED";
        List<HybridRetrievalService.RetrievalHit> local = List.copyOf(localHits.values());
        List<AiSearchService.WebSource> web = List.copyOf(webSources.values());
        ResearchTaskEvidenceCheck.Assessment assessment = evidenceCheck.assess(source, status, local, web);
        return new ResearchTaskScheduler.ResearchFinding(
                taskId, task.question(), source,
                task.dependsOn() == null ? List.of() : task.dependsOn(),
                task.successCriteria(), status, assessment.status(),
                budgetExhausted && callCounts.total() == 0
                        ? ResearchTaskScheduler.TOOL_BUDGET_EXHAUSTED : assessment.reason(),
                local, String.join(System.lineSeparator() + System.lineSeparator(), webAnswers), web,
                String.join("; ", errors), callCounts.local(), callCounts.web(), pages);
    }

    private Map<String, Object> searchWeb(String query, String trigger) {
        String text = normalize(query);
        if (text.isBlank()) return reply("ERROR", "检索词不能为空", List.of());
        lastWebQuery = text;
        String callId = begin("ai_web_search", Channel.WEB, arguments("query", text, trigger));
        if (callId == null) return budgetReply();
        try {
            AiSearchService.AiSearchResult result = aiSearchService.search(text);
            webSuccess = true;
            if (!result.answer().isBlank()) webAnswers.add(result.answer());
            List<Map<String, Object>> views = new ArrayList<>();
            for (AiSearchService.WebSource found : result.sources()) {
                if (found == null || found.url().isBlank()) continue;
                String key = UrlKeys.key(found.url());
                webSources.putIfAbsent(key, found);
                views.add(view(webSources.get(key)));
            }
            eventStore.appendToolResult(threadId, turnId, callId, true, result);
            return reply("OK", views.isEmpty() ? "没有返回结果" : "", views);
        }
        catch (RuntimeException exception) {
            String error = message(exception);
            errors.add("WEB: " + error);
            eventStore.appendToolResult(threadId, turnId, callId, false, Map.of("error", error));
            return reply("ERROR", error, List.of());
        }
    }

    private Map<String, Object> searchLocal(String query, String trigger) {
        String text = normalize(query);
        if (text.isBlank()) return reply("ERROR", "检索词不能为空", List.of());
        String callId = begin("local_hybrid_retrieval", Channel.LOCAL, arguments("query", text, trigger));
        if (callId == null) return budgetReply();
        try {
            HybridRetrievalService.RetrievalResult result = retrievalService.search(text);
            localSuccess = true;
            if (result.degraded()) {
                localDegraded = true;
                errors.add("LOCAL_DATA: " + result.errorSummary());
            }
            List<Map<String, Object>> views = new ArrayList<>();
            for (HybridRetrievalService.RetrievalHit hit : result.hits()) {
                if (hit == null || hit.id() == null) continue;
                localHits.putIfAbsent(hit.id(), hit);
                views.add(view(hit));
            }
            eventStore.appendToolResult(threadId, turnId, callId, true, result.toolResult());
            return reply("OK", views.isEmpty() ? "没有返回结果" : "", views);
        }
        catch (RuntimeException exception) {
            String error = message(exception);
            errors.add("LOCAL_DATA: " + error);
            eventStore.appendToolResult(threadId, turnId, callId, false, Map.of("error", error));
            return reply("ERROR", error, List.of());
        }
    }

    private String begin(String toolName, Channel channel, Map<String, Object> arguments) {
        if (stopStore != null) stopStore.check(threadId, turnId);
        if (!budget.tryAcquire()) {
            budgetExhausted = true;
            return null;
        }
        String callId = UUID.randomUUID().toString();
        try {
            eventStore.appendToolCall(threadId, turnId, callId, toolName, arguments);
        }
        catch (RuntimeException exception) {
            budget.release();
            throw exception;
        }
        if (channel != Channel.PAGE) callCounts.record(channel == Channel.WEB);
        return callId;
    }

    private Map<String, Object> arguments(String key, String value, String trigger) {
        Map<String, Object> arguments = new LinkedHashMap<>();
        arguments.put("taskId", task.id());
        arguments.put(key, value);
        arguments.put("mode", ResearchTaskScheduler.MODE_AGENT);
        arguments.put("trigger", trigger);
        return arguments;
    }

    private Map<String, Object> view(AiSearchService.WebSource source) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("evidenceId", source.evidenceId());
        view.put("title", source.title());
        view.put("url", source.url());
        view.put("publishedAt", source.publishedAt());
        view.put("origin", source.evidenceOrigin());
        view.put("text", clip(source.evidenceText(), source.isVerified() ? PAGE_CHARS : FRAGMENT_CHARS));
        return view;
    }

    private Map<String, Object> view(HybridRetrievalService.RetrievalHit hit) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", hit.id());
        view.put("title", hit.parentTitle() == null ? "" : hit.parentTitle());
        String text = hit.text() == null || hit.text().isBlank() ? hit.parentText() : hit.text();
        view.put("text", clip(text, FRAGMENT_CHARS));
        return view;
    }

    private Map<String, Object> budgetReply() {
        return reply("BUDGET_EXHAUSTED", ResearchTaskScheduler.TOOL_BUDGET_EXHAUSTED + "，请直接结束", List.of());
    }

    private Map<String, Object> reply(String status, String message, List<Map<String, Object>> results) {
        Map<String, Object> reply = new LinkedHashMap<>();
        reply.put("status", status);
        if (message != null && !message.isBlank()) reply.put("message", message);
        reply.put("results", results);
        reply.put("remainingToolCalls", budget.remaining());
        reply.put("remainingPageReads", Math.max(0, maxPages - pages));
        return reply;
    }

    private boolean needsLocal() {
        return "LOCAL_DATA".equals(source) || "BOTH".equals(source);
    }

    private boolean needsWeb() {
        return "WEB".equals(source) || "BOTH".equals(source);
    }

    private static String normalize(String value) {
        return value == null ? "" : value.strip();
    }

    private static String clip(String text, int limit) {
        if (text == null) return "";
        return text.length() <= limit ? text : text.substring(0, limit) + "…[已截断]";
    }

    private static String message(RuntimeException exception) {
        return exception.getMessage() == null || exception.getMessage().isBlank()
                ? exception.getClass().getSimpleName() : exception.getMessage();
    }
}