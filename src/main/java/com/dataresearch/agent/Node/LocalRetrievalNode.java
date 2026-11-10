package com.dataresearch.agent.Node;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.action.NodeAction;
import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.service.HybridRetrievalService;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 为 LOCAL_DATA 和 BOTH 路线检索本地证据。
 * 第二个node
 */
public final class LocalRetrievalNode implements NodeAction {

    private final HybridRetrievalService retrievalService;
    private final ConversationEventStore eventStore;

    public LocalRetrievalNode(HybridRetrievalService retrievalService, ConversationEventStore eventStore) {
        this.retrievalService = retrievalService;
        this.eventStore = eventStore;
    }

    /** 读取图中的检索词，将命中资料和执行状态返回给后续节点。 */
    @Override
    public Map<String, Object> apply(OverAllState state) {
        String query = state.value("search_query", "");
        if (query == null || query.isBlank()) {
            throw new IllegalStateException("本地检索缺少 search_query");
        }
        String threadId = required(state, "thread_id");
        String turnId = required(state, "turn_id");
        // tool_call_count表示本轮对累积了多少次工具调用
        int toolCallCount = integer(state.value("tool_call_count", 0)) + 1;

        // 与 DEEP 路径的工具名一致，压缩后仍能按 callId 找回检索原文。
        String callId = UUID.randomUUID().toString();
        eventStore.appendToolCall(threadId, turnId, callId,
                "local_hybrid_retrieval", Map.of("query", query));
        try {
            HybridRetrievalService.RetrievalResult result = retrievalService.search(query);
            eventStore.appendToolResult(threadId, turnId, callId, true, result.toolResult());
            // 单个检索通道失败时保留另一通道的结果，并标记本轮为部分完成。
            if (result.degraded()) {
                return Map.of("retrieval_hits", result.hits(), "execution_status", "PARTIAL",
                        "execution_error", result.errorSummary(), "tool_call_count", toolCallCount);
            }
            return Map.of("retrieval_hits", result.hits(), "execution_status", "RUNNING",
                    "tool_call_count", toolCallCount);
        }
        catch (RuntimeException exception) {
            String message = message(exception);
            eventStore.appendToolResult(threadId, turnId, callId, false, Map.of("error", message));
            return Map.of("retrieval_hits", List.of(),
                    "execution_status", "PARTIAL", "execution_error", message,
                    "tool_call_count", toolCallCount);
        }
    }

    private String required(OverAllState state, String key) {
        String value = String.valueOf(state.value(key, ""));
        if (value.isBlank()) {
            throw new IllegalStateException("本地检索缺少 " + key);
        }
        return value;
    }

    private int integer(Object value) {
        // 由于这个map可能经历序列化和反序列化，所以要先转为string，再转为int
        return Integer.parseInt(String.valueOf(value == null ? 0 : value));
    }

    private String message(RuntimeException exception) {
        return exception.getMessage() == null ? exception.getClass().getSimpleName() : exception.getMessage();
    }
}
