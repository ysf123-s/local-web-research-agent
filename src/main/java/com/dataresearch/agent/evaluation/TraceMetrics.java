package com.dataresearch.agent.evaluation;

import com.dataresearch.agent.context.ConversationEventStore;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 从本轮事件档案统计工具与模型调用。llmRetries 只数事件里 attempt 大于 1 的业务重试；
 * Spring AI 传输层的自动重试不写事件，不在其中。供应商没返回用量的调用不计入 Token，llmUsageReported 记录有用量的次数。
 */
public record TraceMetrics(int toolCalls, int toolFailures, Map<String, Integer> toolsByName,
        List<String> skillsRead, int llmCalls, int llmFailures, int llmRetries, int llmUsageReported,
        long promptTokens, long completionTokens, long llmMillis, Map<String, Integer> llmByStage) {

    public static final TraceMetrics EMPTY = new TraceMetrics(0, 0, Map.of(), List.of(), 0, 0, 0, 0, 0, 0, 0, Map.of());

    public TraceMetrics {
        toolsByName = toolsByName == null ? Map.of() : Map.copyOf(toolsByName);
        skillsRead = skillsRead == null ? List.of() : List.copyOf(skillsRead);
        llmByStage = llmByStage == null ? Map.of() : Map.copyOf(llmByStage);
    }

    public static TraceMetrics from(List<ConversationEventStore.TurnEvent> events) {
        if (events == null || events.isEmpty()) return EMPTY;
        int toolCalls = 0;
        int toolFailures = 0;
        int llmCalls = 0;
        int llmFailures = 0;
        int llmRetries = 0;
        int usageReported = 0;
        long promptTokens = 0;
        long completionTokens = 0;
        long llmMillis = 0;
        Map<String, Integer> tools = new TreeMap<>();
        Map<String, Integer> stages = new TreeMap<>();
        List<String> skills = new ArrayList<>();
        for (ConversationEventStore.TurnEvent event : events) {
            JsonNode payload = event.payload();
            switch (event.type()) {
                case TOOL_CALL -> {
                    toolCalls++;
                    String name = payload.path("toolName").asText("");
                    tools.merge(name, 1, Integer::sum);
                    String skill = payload.path("arguments").path("name").asText("");
                    if ("read_skill".equals(name) && !skill.isBlank()) skills.add(skill);
                }
                case TOOL_RESULT -> {
                    if (!payload.path("success").asBoolean(false)) toolFailures++;
                }
                case LLM_CALL -> {
                    llmCalls++;
                    stages.merge(payload.path("stage").asText(""), 1, Integer::sum);
                    if (payload.path("attempt").asInt(1) > 1) llmRetries++;
                }
                case LLM_RESULT -> {
                    if (!"OK".equals(payload.path("outcome").asText(""))) llmFailures++;
                    llmMillis += payload.path("durationMillis").asLong(0);
                    JsonNode prompt = payload.path("promptTokens");
                    if (prompt.isNumber()) {
                        usageReported++;
                        promptTokens += prompt.asLong();
                        completionTokens += payload.path("completionTokens").asLong(0);
                    }
                }
                default -> {
                }
            }
        }
        return new TraceMetrics(toolCalls, toolFailures, tools, skills, llmCalls, llmFailures, llmRetries,
                usageReported, promptTokens, completionTokens, llmMillis, stages);
    }
}
