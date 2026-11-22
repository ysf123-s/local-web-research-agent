package com.dataresearch.agent.Node;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.action.NodeAction;
import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.context.LlmCallRecorder;
import com.dataresearch.agent.context.WorkingContext;
import com.dataresearch.agent.prompt.PromptLoader;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

public class EntryNode implements NodeAction {

    private static final PromptTemplate PROMPT_TEMPLATE =
            new PromptTemplate(PromptLoader.load("entry-classification"));
    private static final int MAX_ATTEMPTS = 2;

    private final ChatClient chatClient;
    private final WorkingContext workingContext;
    private final ConversationEventStore eventStore;
    private final LlmCallRecorder llmCalls;

    private final BeanOutputConverter<EntryResult> converter =
            new BeanOutputConverter<>(EntryResult.class);

    public EntryNode(
            ChatClient.Builder chatClientBuilder,
            WorkingContext workingContext,
            ConversationEventStore eventStore) {
        this.chatClient = chatClientBuilder.build();
        this.workingContext = workingContext;
        this.eventStore = eventStore;
        this.llmCalls = new LlmCallRecorder(eventStore);
    }

    @Override
    public Map<String, Object> apply(OverAllState state) {
        String question = String.valueOf(state.value("input", ""));
        String threadId = String.valueOf(state.value("thread_id", ""));
        String turnId = String.valueOf(state.value("turn_id", ""));
        long currentUserEventId = Long.parseLong(
                String.valueOf(state.value("current_user_event_id", "")));
        // 恢复时优先复用已保存的直接回答，避免再次生成和写入。
        var savedDirect = eventStore.findDirectAnswer(threadId, turnId, currentUserEventId);
        if (savedDirect.isPresent()) return updates(savedDirect.get());
        // 处理上下文
        Prompt prompt = workingContext.prepare(threadId, turnId, currentUserEventId,
                PROMPT_TEMPLATE.render(Map.of("format", converter.getFormat())), question);

        // 让模型选择资料路线、研究模式和检索词，再由代码校验返回值。
        // 输出格式错误（例如 JSON 非法转义）或校验不通过时再请求一次；校验放在记录区间内，失败的那次与自己的用量记在同一条事件上。
        ConversationEventStore.DirectAnswer direct = null;
        RuntimeException lastFailure = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS && direct == null; attempt++) {
            try {
                direct = llmCalls.record(threadId, turnId, "EntryNode", attempt,
                        chatClient.prompt(prompt).call(), output -> toDirectAnswer(converter.convert(output)));
            }
            catch (RuntimeException exception) {
                lastFailure = exception;
            }
        }
        if (direct == null) {
            throw new IllegalStateException("入口模型连续 " + MAX_ATTEMPTS + " 次未返回有效结果: "
                    + (lastFailure.getMessage() == null ? lastFailure.getClass().getSimpleName()
                    : lastFailure.getMessage()), lastFailure);
        }
        if ("DIRECT".equals(direct.route())) {
            //若另一个并发执行已保存本轮结果，则以已提交的结果为准。
            // saveDriectAnswer方法返回的就是Direct，就是存储的那条消息
            return updates(eventStore.saveDirectAnswer(threadId, turnId, currentUserEventId, direct));
        }
        return updates(direct);
    }

    private ConversationEventStore.DirectAnswer toDirectAnswer(EntryResult result) {
        if (result == null) throw new IllegalStateException("入口模型没有返回结果");
        String route = normalizeRoute(result.route());
        String researchMode = normalizeResearchMode(result.researchMode());
        String answer = result.answer() == null ? "" : result.answer();
        String searchQuery = result.searchQuery() == null ? "" : result.searchQuery();
        validateResult(route, researchMode, answer, searchQuery);
        return new ConversationEventStore.DirectAnswer(route, researchMode, answer, searchQuery);
    }

    private Map<String, Object> updates(ConversationEventStore.DirectAnswer direct) {
        String route = direct.route();
        String researchMode = direct.researchMode();
        String answer = direct.answer();
        String searchQuery = direct.searchQuery();
        Map<String, Object> updates = new HashMap<>();
        updates.put("route", route);
        // 兼容当前控制器；后续图的条件边以 route 为唯一判断依据。
        updates.put("requires_research", !"DIRECT".equals(route));
        updates.put("answer", answer);
        // 只重置本轮结构化回答；历史对话仍从事件档案读取。
        updates.put("answer_claims", java.util.List.of());
        updates.put("answer_sources", java.util.List.of());
        updates.put("answer_unsupported_claims", 0);
        updates.put("answer_invalid_citations", 0);
        updates.put("answer_mismatched_citations", 0);
        updates.put("search_query", searchQuery);
        updates.put("research_mode", researchMode);
        updates.put("research_plan_status", "NOT_PLANNED");
        updates.put("research_goal", "");
        updates.put("research_tasks", java.util.List.of());
        updates.put("research_task_count", 0);
        updates.put("research_task_status", "NOT_STARTED");
        updates.put("research_tasks_completed", 0);
        updates.put("research_tasks_supported", 0);
        updates.put("research_tasks_unresolved", 0);
        updates.put("research_repair_attempts", 0);
        updates.put("task_repairs", java.util.List.of());
        updates.put("research_findings", java.util.List.of());
        updates.put("supported_findings", java.util.List.of());
        updates.put("unresolved_findings", java.util.List.of());
        // 同一 thread 的 Checkpoint 会恢复上轮状态，先清空本轮检索和证据判定字段。
        updates.put("retrieval_hits", java.util.List.of());
        updates.put("web_query", searchQuery);
        updates.put("web_attempts", 0);
        updates.put("web_search_count", 0);
        updates.put("web_source_check_count", 0);
        updates.put("source_check_attempts", 0);
        updates.put("source_check_urls", java.util.List.of());
        updates.put("web_source_check_status", "NOT_USED");
        updates.put("web_source_check_error", "");
        updates.put("tool_call_count", 0);
        updates.put("web_answer", "");
        updates.put("web_evidence", java.util.List.of());
        updates.put("web_sources", java.util.List.of());
        updates.put("web_status", "NOT_USED");
        updates.put("web_error", "");
        updates.put("evidence_status", "NOT_CHECKED");
        updates.put("evidence_gap", "");
        updates.put("evidence_next", "FINAL");
        updates.put("execution_status", answer.isBlank() ? "RUNNING" : "SUCCESS");
        updates.put("execution_error", "");
        return updates;
    }

    private String normalizeRoute(String route) {
        if (route == null || route.isBlank()) {
            throw new IllegalStateException("入口模型未返回 route");
        }
        String normalized = route.trim().toUpperCase(Locale.ROOT);
        if (!normalized.equals("DIRECT") && !normalized.equals("LOCAL_DATA")
                && !normalized.equals("WEB") && !normalized.equals("BOTH")) {
            throw new IllegalStateException("入口模型返回了未知 route: " + route);
        }
        return normalized;
    }

    private String normalizeResearchMode(String researchMode) {
        if (researchMode == null || researchMode.isBlank()) {
            throw new IllegalStateException("入口模型未返回 researchMode");
        }
        String normalized = researchMode.trim().toUpperCase(Locale.ROOT);
        if (!normalized.equals("SIMPLE") && !normalized.equals("DEEP")) {
            throw new IllegalStateException("入口模型返回了未知 researchMode: " + researchMode);
        }
        return normalized;
    }

    private void validateResult(
            String route,
            String researchMode,
            String answer,
            String searchQuery) {
        if ("DIRECT".equals(route)) {
            if (answer.isBlank() || !searchQuery.isBlank() || !"SIMPLE".equals(researchMode)) {
                throw new IllegalStateException(
                        "DIRECT 结果必须是 SIMPLE，有 answer，且 searchQuery 为空");
            }
            return;
        }
        if (!answer.isBlank() || searchQuery.isBlank()) {
            throw new IllegalStateException(
                    "研究路线必须没有 answer，且必须有 searchQuery: " + route);
        }
    }

    public record EntryResult(
            String route,
            String researchMode,
            String answer,
            String searchQuery) {
    }
}
