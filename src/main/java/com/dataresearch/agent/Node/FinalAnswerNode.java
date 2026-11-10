package com.dataresearch.agent.Node;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.action.NodeAction;
import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.context.LlmCallRecorder;
import com.dataresearch.agent.context.WorkingContext;
import com.dataresearch.agent.prompt.PromptLoader;
import com.dataresearch.agent.service.AnswerCitations;
import com.dataresearch.agent.service.EvidenceInput;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.converter.BeanOutputConverter;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 判断已收集的证据，并为研究路线生成最终回答。 */
public final class FinalAnswerNode implements NodeAction {

    private static final PromptTemplate PROMPT_TEMPLATE =
            new PromptTemplate(PromptLoader.load("final-answer"));
    private static final PromptTemplate INPUT_TEMPLATE =
            new PromptTemplate(PromptLoader.load("final-answer-input"));

    private final ChatClient chatClient;
    private final WorkingContext workingContext;
    private final ConversationEventStore eventStore;
    private final LlmCallRecorder llmCalls;
    private final ObjectMapper mapper;
    private final BeanOutputConverter<FinalAnswerResult> converter =
            new BeanOutputConverter<>(FinalAnswerResult.class);

    public FinalAnswerNode(
            ChatClient.Builder chatClientBuilder,
            WorkingContext workingContext,
            ConversationEventStore eventStore,
            ObjectMapper mapper) {
        this.chatClient = chatClientBuilder.build();
        this.workingContext = workingContext;
        this.eventStore = eventStore;
        this.llmCalls = new LlmCallRecorder(eventStore);
        this.mapper = mapper;
    }

    @Override
    public Map<String, Object> apply(OverAllState state) {
        String question = String.valueOf(state.value("input", ""));
        String route = String.valueOf(state.value("route", ""));

        // 判断执行过程是否发生过部分失败/降级容错
        String executionStatus = String.valueOf(state.value("execution_status", "RUNNING"));
        if ("FAILED".equals(executionStatus)
                && String.valueOf(state.value("answer", "")).isBlank()) {
            return Map.of("answer", "", "execution_status", "FAILED",
                    "execution_error", text(state.value("execution_error", "研究流程执行失败")));
        }
        String threadId = required(state, "thread_id");
        String turnId = required(state, "turn_id");
        // 数据库中的id
        long currentUserEventId = Long.parseLong(required(state, "current_user_event_id"));

        // 本轮已有完整回答时直接复用，避免恢复执行产生重复回答。
        var saved = eventStore.findFinalAnswer(threadId, turnId, currentUserEventId);
        if (saved.isPresent()) return saved.get();

        // 整理本轮证据和缺口作为当前输入，再由 WorkingContext 补上历史消息。
        Map<String, Object> values = new HashMap<>();
        values.put("question", question);
        values.put("route", route);
        values.put("webAnswer", text(state.value("web_answer", "")));
        values.put("webStatus", text(state.value("web_status", "NOT_USED")));
        values.put("webError", text(state.value("web_error", "")));
        values.put("evidenceReport", text(state.value("evidence_status", "NOT_CHECKED"))
                + ": " + text(state.value("evidence_gap", "")));
        EvidenceInput evidence = new EvidenceInput(mapper, workingContext.inputBudget(), question,
                state.value("retrieval_hits", List.of()),
                state.value("web_evidence", List.of()),
                state.value("supported_findings", List.of()),
                state.value("unresolved_findings", List.of()), true);

        Prompt prompt = workingContext.prepareBounded(threadId, turnId, currentUserEventId,
                PROMPT_TEMPLATE.render(Map.of("format", converter.getFormat())),
                allowance -> evidence.fit(INPUT_TEMPLATE, values, allowance));

        AnswerCitations.CitedAnswer cited;
        try {
            // 调用LLM
            FinalAnswerResult result = llmCalls.record(threadId, turnId, "FinalAnswerNode", 1,
                    chatClient.prompt(prompt).call(), converter::convert);
            // 整合网络搜索和本地搜到SourceRef
            List<AnswerCitations.SourceRef> available = AnswerCitations.citableSources(
                    state.value("web_evidence", List.of()), state.value("retrieval_hits", List.of()), mapper)
                    .stream().filter(source -> evidence.readableIds().contains(source.id())).toList();
            List<AnswerCitations.Claim> claims = result == null ||
                    result.claims() == null ? List.of() : result.claims();
            String unresolved = result == null ? "" : text(result.unresolved());

            // 用这里LLM返回的整机id和fit方法中已经排除的做对比，比对上了就直接扔了，防止幻觉
            if (!evidence.withheldIds().isEmpty()) {
                // 这是输入可用性保护：不判断陈述语义，不让未展示正文的引用变成确定结论。
                claims = available.isEmpty() ? List.of() : claims.stream()
                        .filter(claim -> !usesWithheldEvidence(claim, evidence)).toList();
                unresolved = (unresolved.isBlank() ? "" : unresolved + "\n")
                        + "部分来源的事实与限定条件无法同时放入输入预算，相关结论未能确认。";
            }
            // 对LLM给的每一条结果进行评级
            cited = AnswerCitations.assemble(
                    claims, unresolved, available);
        }
        catch (RuntimeException exception) {
            return Map.of("answer", "", "execution_status", "FAILED",
                    "execution_error", message(exception));
        }
        String answer = cited.answer();
        if (answer.isBlank()) {
            return Map.of("answer", "", "execution_status", "FAILED",
                    "execution_error", "最终回答模型没有返回任何结论或未确认说明");
        }
        Map<String, Object> updates = new HashMap<>();
        updates.put("answer", answer);
        updates.put("answer_claims", cited.claims());
        updates.put("answer_sources", cited.sources());
        updates.put("answer_unsupported_claims", cited.unsupportedClaims());
        updates.put("answer_invalid_citations", cited.invalidCitations());
        updates.put("answer_mismatched_citations", cited.mismatchedCitations());
        boolean partial = "PARTIAL".equals(executionStatus);
        updates.put("execution_status", partial ? "PARTIAL" : "SUCCESS");
        updates.put("execution_error", partial ? text(state.value("execution_error", "")) : "");
        // 返回前保存完整结果；写入失败时必须保留旧图保存点，使本轮仍可恢复。
        return eventStore.saveFinalAnswer(threadId, turnId, currentUserEventId, updates);
    }

    private boolean usesWithheldEvidence(AnswerCitations.Claim claim, EvidenceInput evidence) {
        if (claim == null || claim.evidenceIds() == null) return false;
        // 与引用组装器一致，编号比较忽略大小写和首尾空白。
        return claim.evidenceIds().stream().filter(java.util.Objects::nonNull)
                .anyMatch(id -> evidence.withheldIds().stream()
                        .anyMatch(withheld -> withheld.equalsIgnoreCase(id.strip())));
    }

    private String message(RuntimeException exception) {
        return exception.getMessage() == null ? exception.getClass().getSimpleName() : exception.getMessage();
    }

    private String required(OverAllState state, String key) {
        String value = String.valueOf(state.value(key, ""));
        if (value.isBlank()) {
            throw new IllegalStateException("最终回答缺少 " + key);
        }
        return value;
    }

    private String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    /**
     * claims：每项包含一条事实陈述及其引用的证据编号；
     * unresolved：尚未解决的缺口和冲突。
     */
    public record FinalAnswerResult(List<AnswerCitations.Claim> claims, String unresolved) {
    }
}
