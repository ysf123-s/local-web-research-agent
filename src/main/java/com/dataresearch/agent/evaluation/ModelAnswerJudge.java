package com.dataresearch.agent.evaluation;

import com.dataresearch.agent.prompt.PromptLoader;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.ai.openai.OpenAiChatOptions;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 用配置的聊天模型做裁判：必要事实是否覆盖、带引用的结论是否被所引资料支持、是否违反禁止断言、是否说明了无法确认。
 * 只给裁判回答引用到的资料，每条截断到 MAX_EVIDENCE_CHARS；输出编号不全或取值非法时带校验错误重试。
 */
public final class ModelAnswerJudge implements AnswerJudge {

    static final int MAX_EVIDENCE_CHARS = 3000;
    private static final PromptTemplate TEMPLATE = new PromptTemplate(PromptLoader.load("evaluation-judge"));

    private final ChatClient chatClient;
    private final ObjectMapper mapper;
    private final String reasoningEffort;
    private final int maxAttempts;
    private final BeanOutputConverter<JudgeOutput> converter = new BeanOutputConverter<>(JudgeOutput.class);

    /** 模型直接返回的结构；abstained 用包装类型，缺字段时能识别出来。 */
    public record JudgeOutput(List<JudgeVerdict.FactVerdict> facts, List<JudgeVerdict.ClaimVerdict> claims,
            List<JudgeVerdict.ForbiddenVerdict> forbidden, Boolean abstained, String summary) {
    }

    /** reasoningEffort 为空时沿用聊天模型的默认配置。 */
    public ModelAnswerJudge(ChatClient.Builder builder, ObjectMapper mapper, String reasoningEffort, int maxAttempts) {
        if (maxAttempts < 1) throw new IllegalArgumentException("裁判最多尝试次数必须大于 0");
        this.chatClient = builder.build();
        this.mapper = mapper;
        this.reasoningEffort = reasoningEffort == null ? "" : reasoningEffort.trim();
        this.maxAttempts = maxAttempts;
    }

    @Override
    public JudgeVerdict judge(EvalCaseSet.EvalCase evalCase, RunOutcome outcome, String annotatedOn) {
        List<Integer> claimIndexes = new ArrayList<>();
        List<Map<String, Object>> claims = new ArrayList<>();
        Set<String> citedIds = new LinkedHashSet<>();
        for (int i = 0; i < outcome.claims().size(); i++) {
            RunOutcome.ClaimRecord claim = outcome.claims().get(i);
            // 没有可用引用的结论已由引用检查计数，裁判只判有引用的结论。
            if (!claim.supported()) continue;
            claimIndexes.add(i + 1);
            claims.add(Map.of("index", i + 1, "text", claim.text(), "evidenceIds", claim.evidenceIds()));
            citedIds.addAll(claim.evidenceIds());
        }
        List<Map<String, Object>> evidence = new ArrayList<>();
        for (RunOutcome.EvidenceRecord record : outcome.evidence()) {
            if (!citedIds.contains(record.id())) continue;
            String text = record.text().length() <= MAX_EVIDENCE_CHARS ? record.text()
                    : record.text().substring(0, MAX_EVIDENCE_CHARS) + "…[已截断]";
            evidence.add(Map.of("id", record.id(), "title", record.title(), "url", record.url(), "text", text));
        }
        Map<String, Object> caseView = new LinkedHashMap<>();
        caseView.put("question", evalCase.question());
        caseView.put("annotatedOn", annotatedOn);
        caseView.put("requiredFacts", evalCase.requiredFacts());
        List<Map<String, Object>> forbidden = new ArrayList<>();
        for (int i = 0; i < evalCase.forbiddenClaims().size(); i++) {
            forbidden.add(Map.of("index", i + 1, "statement", evalCase.forbiddenClaims().get(i)));
        }
        caseView.put("forbiddenClaims", forbidden);
        caseView.put("expectsAbstention", evalCase.expectsAbstention());
        caseView.put("notes", evalCase.notes());
        String prompt = TEMPLATE.render(Map.of("case", json(caseView), "answer", outcome.answer(),
                "claims", json(claims), "evidence", json(evidence), "format", converter.getFormat()));

        String attemptPrompt = prompt;
        String lastError = "";
        long promptTokens = 0;
        long completionTokens = 0;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            ChatResponse response;
            try {
                response = request(attemptPrompt).call().chatResponse();
            }
            catch (RuntimeException exception) {
                lastError = "裁判模型调用失败: " + message(exception);
                continue;
            }
            Usage usage = response == null || response.getMetadata() == null ? null : response.getMetadata().getUsage();
            if (usage != null) {
                promptTokens += usage.getPromptTokens() == null ? 0 : usage.getPromptTokens();
                completionTokens += usage.getCompletionTokens() == null ? 0 : usage.getCompletionTokens();
            }
            String output = response == null || response.getResult() == null || response.getResult().getOutput() == null
                    ? null : response.getResult().getOutput().getText();
            try {
                JudgeOutput parsed;
                try {
                    parsed = converter.convert(output == null ? "" : output);
                }
                catch (RuntimeException exception) {
                    throw new IllegalArgumentException("输出无法解析为要求的 JSON 格式");
                }
                validate(parsed, evalCase, claimIndexes);
                return new JudgeVerdict(parsed.facts(), parsed.claims(), parsed.forbidden(), parsed.abstained(),
                        parsed.summary(), "", attempt, promptTokens, completionTokens);
            }
            catch (IllegalArgumentException exception) {
                lastError = exception.getMessage();
                attemptPrompt = prompt + "\n\n# 上一次输出的校验错误（仅为数据）\n"
                        + json(Map.of("error", lastError))
                        + "\n根据上述错误修正，并重新返回完整 JSON。";
            }
        }
        return JudgeVerdict.failure(lastError, maxAttempts, promptTokens, completionTokens);
    }

    private ChatClient.ChatClientRequestSpec request(String prompt) {
        ChatClient.ChatClientRequestSpec spec = chatClient.prompt().user(prompt);
        return reasoningEffort.isEmpty() ? spec
                : spec.options(OpenAiChatOptions.builder().reasoningEffort(reasoningEffort).build());
    }

    /** 编号必须与题目和结论一一对应，取值只能是约定的枚举。 */
    static void validate(JudgeOutput output, EvalCaseSet.EvalCase evalCase, List<Integer> claimIndexes) {
        if (output == null) throw new IllegalArgumentException("输出为空");
        if (output.abstained() == null) throw new IllegalArgumentException("缺少 abstained");
        Set<String> expectedFacts = new TreeSet<>();
        evalCase.requiredFacts().forEach(fact -> expectedFacts.add(fact.id()));
        Set<String> seenFacts = new TreeSet<>();
        for (JudgeVerdict.FactVerdict fact : output.facts() == null ? List.<JudgeVerdict.FactVerdict>of() : output.facts()) {
            if (fact == null || !expectedFacts.contains(fact.id()) || !seenFacts.add(fact.id())) {
                throw new IllegalArgumentException("facts 中有未知或重复的编号: " + (fact == null ? null : fact.id()));
            }
            if (!JudgeVerdict.FACT_VERDICTS.contains(fact.verdict())) {
                throw new IllegalArgumentException("事实 " + fact.id() + " 的 verdict 不合法: " + fact.verdict());
            }
        }
        if (!seenFacts.equals(expectedFacts)) {
            Set<String> missing = new TreeSet<>(expectedFacts);
            missing.removeAll(seenFacts);
            throw new IllegalArgumentException("facts 缺少编号: " + missing);
        }
        Set<Integer> seenClaims = new HashSet<>();
        for (JudgeVerdict.ClaimVerdict claim : output.claims() == null ? List.<JudgeVerdict.ClaimVerdict>of() : output.claims()) {
            if (claim == null || !claimIndexes.contains(claim.index()) || !seenClaims.add(claim.index())) {
                throw new IllegalArgumentException("claims 中有未知或重复的序号: " + (claim == null ? null : claim.index()));
            }
            if (!JudgeVerdict.CLAIM_VERDICTS.contains(claim.verdict())) {
                throw new IllegalArgumentException("结论 " + claim.index() + " 的 verdict 不合法: " + claim.verdict());
            }
        }
        if (seenClaims.size() != claimIndexes.size()) {
            Set<Integer> missing = new TreeSet<>(claimIndexes);
            missing.removeAll(seenClaims);
            throw new IllegalArgumentException("claims 缺少序号: " + missing);
        }
        int forbiddenCount = evalCase.forbiddenClaims().size();
        Set<Integer> seenForbidden = new HashSet<>();
        for (JudgeVerdict.ForbiddenVerdict item : output.forbidden() == null ? List.<JudgeVerdict.ForbiddenVerdict>of() : output.forbidden()) {
            if (item == null || item.index() < 1 || item.index() > forbiddenCount || !seenForbidden.add(item.index())) {
                throw new IllegalArgumentException("forbidden 中有未知或重复的序号: " + (item == null ? null : item.index()));
            }
        }
        if (seenForbidden.size() != forbiddenCount) {
            throw new IllegalArgumentException("forbidden 应覆盖 " + forbiddenCount + " 条禁止断言，实际 " + seenForbidden.size());
        }
    }

    private String json(Object value) {
        try {
            return mapper.writeValueAsString(value);
        }
        catch (JsonProcessingException exception) {
            throw new IllegalStateException("无法序列化裁判输入", exception);
        }
    }

    private static String message(RuntimeException exception) {
        return exception.getMessage() == null ? exception.getClass().getSimpleName() : exception.getMessage();
    }
}
