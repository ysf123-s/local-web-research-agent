package com.dataresearch.agent.Node;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.action.NodeAction;
import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.service.AiSearchService;
import com.dataresearch.agent.service.UrlKeys;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** 调用 AI 搜索，保留生成的回答、带来源链接的内容片段和候选 URL。 */
public final class WebResearchNode implements NodeAction {

    private final AiSearchService aiSearchService;
    private final ConversationEventStore eventStore;

    public WebResearchNode(AiSearchService aiSearchService, ConversationEventStore eventStore) {
        this.aiSearchService = aiSearchService;
        this.eventStore = eventStore;
    }

    @Override
    public Map<String, Object> apply(OverAllState state) {
        // 从OverallState中取数据
        String query = String.valueOf(state.value("web_query", ""));
        String threadId = required(state, "thread_id");
        String turnId = required(state, "turn_id");
        if (query.isBlank()) {
            throw new IllegalStateException("网页调研缺少 web_query");
        }
        int previousAttempts = Integer.parseInt(String.valueOf(state.value("web_attempts", 0)));
        Object searchCount = state.value("web_search_count", 0);
        int previousSearchCount = searchCount == null ? 0 : Integer.parseInt(String.valueOf(searchCount));
        if (previousAttempts >= 2) {
            throw new IllegalStateException("本轮网页检索不能超过两次");
        }

        // 第二次到这里时，整理之前的搜索记录
        List<Object> combinedSources = new ArrayList<>();
        Set<String> knownUrls = new HashSet<>();
        Object previousSources = state.value("web_evidence", List.of());
        if (previousSources instanceof List<?> sources) {
            combinedSources.addAll(sources);
            for (Object source : sources) {
                String url = urlOf(source);
                if (!url.isBlank()) knownUrls.add(UrlKeys.key(url));
            }
        }
        String previousAnswer = String.valueOf(state.value("web_answer", ""));
        String previousStatus = String.valueOf(state.value("web_status", "NOT_USED"));

        String callId = UUID.randomUUID().toString();
        eventStore.appendToolCall(threadId, turnId, callId, "ai_web_search", Map.of("query", query));
        try {
            // 使用已配置的搜索服务，调用记录和结果记录共享同一个 callId。
            AiSearchService.AiSearchResult result = aiSearchService.search(query);
            eventStore.appendToolResult(threadId, turnId, callId, true, result);
            // 二次补查只追加首轮没有的 URL，不覆盖首轮结果（首轮可能已核查过该页）。
            for (AiSearchService.WebSource source : result.sources()) {
                if (source.url().isBlank() || knownUrls.add(UrlKeys.key(source.url()))) {
                    combinedSources.add(source);
                }
            }
            boolean hasCandidates = !combinedSources.isEmpty();
            boolean hasEvidence = combinedSources.stream()
                    // 过滤必须是WebSource对象
                    .filter(AiSearchService.WebSource.class::isInstance)
                    // object转为websource
                    .map(AiSearchService.WebSource.class::cast)
                    // anyMatch只要遇到了一个真就返回true
                    .anyMatch(AiSearchService.WebSource::hasEvidence);
            String combinedAnswer = previousAnswer.isBlank() ? result.answer()
                    : previousAnswer + System.lineSeparator() + System.lineSeparator()
                    + "补查（" + query + "）：" + result.answer();
            // 分别保存搜索答案和带来源的资料，交给后续证据节点判断是否足够。
            return Map.of(
                    "web_answer", combinedAnswer,
                    // 来源出处
                    "web_evidence", combinedSources,
                    // 证据论据
                    "web_sources", combinedSources,
                    "web_status", hasEvidence ? "OK" : hasCandidates ? "CANDIDATES" : "NO_EVIDENCE",
                    "web_error", "",
                    // 进入本节点的尝试次数（防死循环熔断器）。
                    "web_attempts", previousAttempts + 1,
                    // 实际发起外部 Search API 的次数。
                    "web_search_count", previousSearchCount + 1,
                    // 全图全局工具调用总次数。
                    "tool_call_count", integer(state.value("tool_call_count", 0)) + 1);
        }
        catch (RuntimeException exception) {
            String message = exception.getMessage() == null ? exception.getClass().getSimpleName()
                    : exception.getMessage();
            eventStore.appendToolResult(threadId, turnId, callId, false, Map.of("error", message));
            return Map.of(
                    "web_answer", previousAnswer,
                    "web_evidence", combinedSources,
                    "web_sources", combinedSources,
                    "web_status", "OK".equals(previousStatus) || "PARTIAL".equals(previousStatus)
                            ? "PARTIAL" : combinedSources.isEmpty() ? "ERROR" : "CANDIDATES",
                    "web_error", message,
                    "web_attempts", previousAttempts + 1,
                    "web_search_count", previousSearchCount + 1,
                    "tool_call_count", integer(state.value("tool_call_count", 0)) + 1);
        }
    }

    private String required(OverAllState state, String key) {
        String value = String.valueOf(state.value(key, ""));
        if (value.isBlank()) {
            throw new IllegalStateException("网页调研缺少 " + key);
        }
        return value;
    }

    private int integer(Object value) {
        return Integer.parseInt(String.valueOf(value == null ? 0 : value));
    }

    /** 状态中可能是 WebSource 记录，也可能是经过保存和恢复后得到的普通 Map。 */
    private String urlOf(Object source) {
        if (source instanceof AiSearchService.WebSource webSource) {
            return webSource.url();
        }
        if (source instanceof Map<?, ?> map && map.get("url") instanceof String url) {
            return url;
        }
        return "";
    }
}
