package com.dataresearch.agent.Node;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.action.NodeAction;
import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.service.AiSearchService;
import com.dataresearch.agent.service.UrlKeys;
import com.dataresearch.agent.service.WebSourceCheckService;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 只读取 EvidenceGateNode 明确选中的候选网页。 */
public final class WebSourceCheckNode implements NodeAction {

    private final WebSourceCheckService sourceCheckService;
    private final ConversationEventStore eventStore;
    private final ObjectMapper mapper;

    public WebSourceCheckNode(
            WebSourceCheckService sourceCheckService,
            ConversationEventStore eventStore,
            ObjectMapper mapper) {
        this.sourceCheckService = sourceCheckService;
        this.eventStore = eventStore;
        this.mapper = mapper;
    }

    @Override
    public Map<String, Object> apply(OverAllState state) {
        int priorAttempts = integer(state.value("source_check_attempts", 0));
        int priorChecks = integer(state.value("web_source_check_count", 0));
        if (priorAttempts >= WebSourceCheckService.MAX_SIMPLE_PAGES
                || priorChecks >= WebSourceCheckService.MAX_SIMPLE_PAGES) {
            throw new IllegalStateException("SIMPLE 网页来源核查最多两页、两轮");
        }
        List<AiSearchService.WebSource> candidates = readSources(state.value("web_evidence", List.of()));
        List<String> requestedUrls = readUrls(state.value("source_check_urls", List.of()));
        // 按本轮剩余网页名额截取候选来源，避免累计核查超过 SIMPLE 上限。
        List<AiSearchService.WebSource> selected =
                sourceCheckService.selectCandidates(candidates, requestedUrls).stream()
                        .limit(WebSourceCheckService.MAX_SIMPLE_PAGES - priorChecks).toList();
        String query = String.valueOf(state.value("web_query", ""));
        String threadId = required(state, "thread_id");
        String turnId = required(state, "turn_id");
        List<AiSearchService.WebSource> updated = new ArrayList<>(candidates);
        List<String> errors = new ArrayList<>();
        int checked = 0;

        // 先记录全部调用，再并行抓取，最后按原顺序记录结果；事件写入都留在当前线程。
        List<String> callIds = new ArrayList<>();
        for (AiSearchService.WebSource candidate : selected) {
            String callId = UUID.randomUUID().toString();
            callIds.add(callId);
            eventStore.appendToolCall(threadId, turnId, callId, "web_source_check",
                    Map.of("url", candidate.url(), "query", query));
        }
        List<AiSearchService.WebSource> results;
        try {
            // 爬虫
            results = sourceCheckService.fetchAll(selected, query);
        }
        catch (RuntimeException exception) {
            String message = message(exception);
            results = selected.stream().map(candidate -> candidate.failed(message)).toList();
        }

        for (int i = 0; i < selected.size(); i++) {
            AiSearchService.WebSource result = results.get(i);
            eventStore.appendToolResult(threadId, turnId, callIds.get(i), result.isVerified(), result);
            replaceByUrl(updated, result);
            checked++;
            if (!result.isVerified() && !result.fetchError().isBlank()) {
                errors.add(result.url() + ": " + result.fetchError());
            }
        }

        int priorToolCalls = integer(state.value("tool_call_count", 0));
        // 抓页结果按 URL 合并回来源列表，接着回到证据判断节点。
        Map<String, Object> updates = new HashMap<>();
        updates.put("web_evidence", updated);                           // 核心产出
        updates.put("web_sources", updated);
        updates.put("source_check_attempts", priorAttempts + 1);        // 核验轮次累计 +1
        updates.put("source_check_urls", List.of());                    // 极关键：工单结案清空！
        updates.put("web_source_check_count", priorChecks + checked);   // 累计爬取总页数
        updates.put("tool_call_count", priorToolCalls + checked);       // 工具调用总预算计数
        updates.put("web_source_check_status", checked == 0 ? "NO_CANDIDATE"
                : errors.isEmpty() ? "OK" : "PARTIAL");             // 本轮爬虫战况评分:"OK" / "PARTIAL" / "NO_CANDIDATE"
        String previousError = String.valueOf(state.value("web_error", ""));
        updates.put("web_error", joinErrors(previousError, errors));    // 全局网络累积错误
        boolean hasEvidence = updated.stream().anyMatch(AiSearchService.WebSource::hasEvidence);
        updates.put("web_status", hasEvidence ? (errors.isEmpty() ? "OK" : "PARTIAL")
                : updated.isEmpty() ? "NO_EVIDENCE" : "CANDIDATES");
        updates.put("web_source_check_error", String.join("; ", errors));   // 本轮爬取的具体错误信息
        return updates;
    }

    // 反序列化
    private List<AiSearchService.WebSource> readSources(Object raw) {
        if (!(raw instanceof List<?> values)) return List.of();
        return values.stream()
                .map(value -> mapper.convertValue(value, AiSearchService.WebSource.class))
                .toList();
    }

    private List<String> readUrls(Object raw) {
        if (!(raw instanceof List<?> values)) return List.of();
        return values.stream()
                .filter(String.class::isInstance)   // 过滤，只保留string
                .map(String.class::cast)            // 强转为string，等价于 (String) value
                .toList();
    }

    private void replaceByUrl(List<AiSearchService.WebSource> sources, AiSearchService.WebSource replacement) {
        for (int i = 0; i < sources.size(); i++) {
            if (UrlKeys.same(sources.get(i).url(), replacement.url())) {
                sources.set(i, replacement);
                return;
            }
        }
    }

    private String required(OverAllState state, String key) {
        String value = String.valueOf(state.value(key, ""));
        if (value.isBlank()) throw new IllegalStateException("网页核查缺少 " + key);
        return value;
    }

    private int integer(Object raw) {
        return Integer.parseInt(String.valueOf(raw == null ? 0 : raw));
    }

    private String message(RuntimeException exception) {
        return exception.getMessage() == null ? exception.getClass().getSimpleName() : exception.getMessage();
    }

    private String joinErrors(String previous, List<String> current) {
        String currentText = String.join("; ", current);
        if (previous == null || previous.isBlank()) return currentText;
        if (currentText.isBlank()) return previous;
        return previous + "; " + currentText;
    }
}
