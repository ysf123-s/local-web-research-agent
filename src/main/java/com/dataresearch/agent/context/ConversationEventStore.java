package com.dataresearch.agent.context;

import com.dataresearch.agent.mapper.ConversationEventMapper;
import com.dataresearch.agent.mapper.ConversationEventMapper.EventRow;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.dataresearch.agent.service.ResearchStopStore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/** PostgreSQL 中追加式的原始事件及压缩位置；不依赖图 Checkpoint 组装提示词。 */
@Component
public final class ConversationEventStore {

    private static final List<String> FINAL_RESULT_FIELDS = List.of("answer", "answer_claims", "answer_sources",
            "answer_unsupported_claims", "answer_invalid_citations", "answer_mismatched_citations",
            "execution_status", "execution_error");

    private final ConversationEventMapper events;
    private final ObjectMapper mapper;
    private final ResearchStopStore stopStore;

    public ConversationEventStore(ConversationEventMapper events, ObjectMapper mapper) {
        this(events, mapper, null);
    }

    @Autowired
    public ConversationEventStore(ConversationEventMapper events, ObjectMapper mapper, ResearchStopStore stopStore) {
        this.events = events;
        this.mapper = mapper;
        this.stopStore = stopStore;
    }

    /** 先存本轮问题，返回事件编号，供图状态和上下文定位使用。 */
    public long appendUser(String threadId, String turnId, String text) {
        return append(threadId, turnId, EventType.USER_MESSAGE, null, Map.of("text", text));
    }

    /** 即使同步 ask 响应丢失，也能定位原来的对话轮次。 */
    public Optional<StoredEvent> latestUser(String threadId, String turnId) {
        return events.latestUser(threadId, turnId).stream().findFirst().map(this::toEvent);
    }

    public long appendAssistant(String threadId, String turnId, String text) {
        return append(threadId, turnId, EventType.ASSISTANT_MESSAGE, null, Map.of("text", text));
    }

    /** 复用 DIRECT 回答需要完整的分类结果；旧版仅含正文的事件无法安全重放。 */
    public Optional<DirectAnswer> findDirectAnswer(String threadId, String turnId, long userEventId) {
        requireDirect(userEventId > 0, "原用户事件 ID 无效");
        List<StoredEvent> saved = events.findAnswers(threadId, turnId).stream().map(this::toEvent).toList();
        requireDirect(saved.size() <= 1, "本轮已有多条助手记录，无法自动恢复，请先处理历史数据");
        return saved.stream().findFirst().map(event -> directAnswer(event, userEventId));
    }

    /** 模型结果作为一条助手事件提交；入口的固定状态重置由 EntryNode 重建。 */
    public DirectAnswer saveDirectAnswer(String threadId, String turnId, long userEventId, DirectAnswer result) {
        // 幂等，就是查重
        var existing = findDirectAnswer(threadId, turnId, userEventId);
        if (existing.isPresent()) return existing.get();

        validateDirectResult(result);
        Map<String, Object> payload = Map.of(
                "node", "entry_direct",
                "formatVersion", 1,
                "complete", true,
                "currentUserEventId", userEventId,
                "text", result.answer(),
                "result", result);
        String json = toJson(payload);

        return commitAnswer(threadId, turnId, userEventId, () -> {
            List<StoredEvent> inserted = events.insertDirectAnswer(threadId, turnId, json)
                    // 如果插入成功就会返回这条记录
                    .stream().map(this::toEvent).toList();
            return inserted.stream().findFirst().map(event -> directAnswer(event, userEventId))
                    .or(() -> findDirectAnswer(threadId, turnId, userEventId))
                    .orElseThrow(() -> new IllegalStateException("直接回答存档写入后未找到完整结果"));
        });
    }

    // 验证从数据库中拿到的StoredEvent。并将四个需要的封装成DirectAnswer返回。
    private DirectAnswer directAnswer(StoredEvent event, long userEventId) {
        JsonNode payload = event.payload();
        requireDirect("entry_direct".equals(payload.path("node").textValue()),
                "本轮助手记录为旧格式或其他节点结果，缺少完整直接回答，无法自动恢复");
        requireDirect(payload.path("formatVersion").isIntegralNumber()
                && payload.path("formatVersion").canConvertToInt()
                && payload.path("formatVersion").intValue() == 1, "不支持的结果格式版本");
        requireDirect(payload.path("complete").isBoolean() && payload.path("complete").booleanValue(),
                "结果未标记为完整");
        requireDirect(payload.path("currentUserEventId").isIntegralNumber()
                && payload.path("currentUserEventId").canConvertToLong()
                && payload.path("currentUserEventId").longValue() == userEventId, "原用户事件不匹配");
        JsonNode result = payload.path("result");
        requireDirect(result.isObject() && result.size() == 4
                && result.path("route").isTextual() && result.path("researchMode").isTextual()
                && result.path("answer").isTextual() && result.path("searchQuery").isTextual(),
                "结果字段缺失或包含未知字段");
        DirectAnswer direct = new DirectAnswer(
                result.path("route").textValue(),
                result.path("researchMode").textValue(),
                result.path("answer").textValue(),
                result.path("searchQuery").textValue());
        validateDirectResult(direct);
        requireDirect(direct.answer().equals(payload.path("text").textValue()), "正文与完整结果不一致");
        return direct;
    }

    // 检查内容，这里直接回答的一些返回是固定的比如，direct，simple
    private static void validateDirectResult(DirectAnswer result) {
        requireDirect(result != null && "DIRECT".equals(result.route())
                && "SIMPLE".equals(result.researchMode()) && result.answer() != null
                && !result.answer().isBlank()
                && "".equals(result.searchQuery()), "直接回答路由、模式、正文或检索词无效");
    }

    private static void requireDirect(boolean valid, String reason) {
        if (!valid) throw new InvalidDirectAnswer("直接回答存档不可复用：" + reason);
    }

    public record DirectAnswer(String route, String researchMode, String answer, String searchQuery) { }

    public static final class InvalidDirectAnswer extends IllegalStateException {
        public InvalidDirectAnswer(String message) { super(message); }
    }

    /** 只有完整的最终节点快照才能复用；旧版正文记录不能视为尚未保存的结果。 */
    public Optional<Map<String, Object>> findFinalAnswer(String threadId, String turnId, long userEventId) {
        requireFinal(userEventId > 0, "原用户事件 ID 无效");
        List<StoredEvent> saved = events.findAnswers(threadId, turnId).stream().map(this::toEvent).toList();
        requireFinal(saved.size() <= 1, "本轮已有多条助手记录，无法自动恢复，请先处理历史数据");
        return saved.stream().findFirst().map(event -> finalAnswer(event, userEventId));
    }

    /** 正文和全部输出字段一次写入同一行；并发插入时返回已经保存的结果。 */
    public Map<String, Object> saveFinalAnswer(String threadId, String turnId, long userEventId,
            Map<String, Object> updates) {
        var existing = findFinalAnswer(threadId, turnId, userEventId);
        if (existing.isPresent()) return existing.get();
        JsonNode result = mapper.valueToTree(updates);
        validateFinalResult(result);
        Map<String, Object> payload = Map.of("node", "final_answer", "formatVersion", 1,
                "complete", true, "currentUserEventId", userEventId,
                "text", result.path("answer").textValue(), "result", result);
        String json = toJson(payload);
        return commitAnswer(threadId, turnId, userEventId, () -> {
            List<StoredEvent> inserted = events.insertFinalAnswer(threadId, turnId, json).stream().map(this::toEvent).toList();
            return inserted.stream().findFirst().map(event -> finalAnswer(event, userEventId))
                    .or(() -> findFinalAnswer(threadId, turnId, userEventId))
                    .orElseThrow(() -> new IllegalStateException("最终回答存档写入后未找到完整结果"));
        });
    }

    private Map<String, Object> finalAnswer(StoredEvent event, long userEventId) {
        JsonNode payload = event.payload();
        requireFinal("final_answer".equals(payload.path("node").textValue()),
                "本轮助手记录为旧格式，缺少完整结果，无法自动恢复");
        requireFinal(payload.path("formatVersion").isIntegralNumber()
                && payload.path("formatVersion").canConvertToInt()
                && payload.path("formatVersion").intValue() == 1, "不支持的结果格式版本");
        requireFinal(payload.path("complete").isBoolean() && payload.path("complete").booleanValue(),
                "结果未标记为完整");
        requireFinal(payload.path("currentUserEventId").isIntegralNumber()
                && payload.path("currentUserEventId").canConvertToLong()
                && payload.path("currentUserEventId").longValue() == userEventId, "原用户事件不匹配");
        JsonNode result = payload.path("result");
        validateFinalResult(result);
        requireFinal(result.path("answer").textValue().equals(payload.path("text").textValue()),
                "正文与完整结果不一致");
        Map<String, Object> restored = new LinkedHashMap<>();
        for (String field : FINAL_RESULT_FIELDS) restored.put(field, mapper.convertValue(result.get(field), Object.class));
        return restored;
    }

    private void validateFinalResult(JsonNode result) {
        requireFinal(result != null && result.isObject() && result.size() == FINAL_RESULT_FIELDS.size(),
                "结果字段缺失或包含未知字段");
        requireFinal(result.path("answer").isTextual() && !result.path("answer").textValue().isBlank(), "正文为空");
        requireFinal(result.path("answer_claims").isArray() && result.path("answer_sources").isArray(),
                "结论或来源列表缺失");
        requireFinal(Set.of("SUCCESS", "PARTIAL").contains(result.path("execution_status").asText()), "执行状态无效");
        requireFinal(result.path("execution_error").isTextual(), "错误说明缺失");
        for (String field : List.of("answer_unsupported_claims", "answer_invalid_citations", "answer_mismatched_citations")) {
            JsonNode count = result.path(field);
            requireFinal(count.isIntegralNumber() && count.canConvertToInt() && count.intValue() >= 0,
                    "引用统计无效：" + field);
        }
        Set<String> sources = new HashSet<>();
        for (JsonNode source : result.path("answer_sources")) {
            requireFinal(source.path("id").isTextual() && !source.path("id").textValue().isBlank()
                    && sources.add(source.path("id").textValue()), "来源编号缺失或重复");
            requireFinal(Set.of("WEB", "LOCAL").contains(source.path("kind").asText())
                    && source.path("title").isTextual() && source.path("url").isTextual(), "来源字段不完整");
        }
        int unsupported = 0, invalid = 0, mismatched = 0;
        for (JsonNode claim : result.path("answer_claims")) {
            requireFinal(claim.path("text").isTextual() && !claim.path("text").textValue().isBlank()
                    && claim.path("supported").isBoolean(), "结论字段不完整");
            for (String field : List.of("evidenceIds", "invalidEvidenceIds", "mismatchedEvidenceIds")) {
                requireFinal(claim.path(field).isArray(), "结论引用列表缺失：" + field);
                for (JsonNode id : claim.path(field)) requireFinal(id.isTextual() && !id.textValue().isBlank(), "结论引用编号无效");
            }
            requireFinal(Set.of("MATCHED", "UNMATCHED", "NOT_CHECKED").contains(claim.path("textCheck").asText()),
                    "引用诊断状态缺失");
            requireFinal(claim.path("supported").booleanValue() == !claim.path("evidenceIds").isEmpty(), "引用支持标记不一致");
            for (JsonNode id : claim.path("evidenceIds")) requireFinal(sources.contains(id.textValue()), "引用来源缺失");
            if (!claim.path("supported").booleanValue()) unsupported++;
            invalid += claim.path("invalidEvidenceIds").size();
            mismatched += claim.path("mismatchedEvidenceIds").size();
        }
        requireFinal(unsupported == result.path("answer_unsupported_claims").intValue()
                && invalid == result.path("answer_invalid_citations").intValue()
                && mismatched == result.path("answer_mismatched_citations").intValue(), "引用统计与结论不一致");
    }

    private static void requireFinal(boolean valid, String reason) {
        if (!valid) throw new InvalidFinalAnswer("最终回答存档不可复用：" + reason);
    }

    public static final class InvalidFinalAnswer extends IllegalStateException {
        public InvalidFinalAnswer(String message) { super(message); }
    }

    /** 后续工具节点在执行工具前调用；callId 用于关联结果。 */
    public long appendToolCall(String threadId, String turnId, String callId,
            String toolName, Object arguments) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("toolName", toolName);
        payload.put("arguments", arguments);
        return append(threadId, turnId, EventType.TOOL_CALL, callId, payload);
    }

    /** 后续工具节点执行完毕调用，失败结果同样保留。 */
    public long appendToolResult(String threadId, String turnId, String callId,
            boolean success, Object result) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("success", success);
        payload.put("result", result);
        return append(threadId, turnId, EventType.TOOL_RESULT, callId, payload);
    }

    /** 模型调用前调用；callId 用于关联结果，attempt 从 1 开始计数重试。 */
    public long appendLlmCall(String threadId, String turnId, String callId,
            String stage, int attempt) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("stage", stage);
        payload.put("attempt", attempt);
        return append(threadId, turnId, EventType.LLM_CALL, callId, payload);
    }

    /** 模型调用结束后调用，失败同样保留；usage 为 null 表示供应商没返回用量。 */
    public long appendLlmResult(String threadId, String turnId, String callId,
            String outcome, long durationMillis, LlmUsage usage, String error) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("outcome", outcome);
        payload.put("durationMillis", durationMillis);
        payload.put("error", error);
        if (usage != null) {
            payload.put("model", usage.model());
            payload.put("promptTokens", usage.promptTokens());
            payload.put("completionTokens", usage.completionTokens());
            payload.put("totalTokens", usage.totalTokens());
            payload.put("finishReason", usage.finishReason());
        }
        return append(threadId, turnId, EventType.LLM_RESULT, callId, payload);
    }

    /** 推送进度用：读取某一轮在 afterId 之后的事件，按编号升序，最多 limit 条。 */
    public List<TurnEvent> turnEvents(String threadId, String turnId, long afterId, int limit) {
        return events.turnEvents(threadId, turnId, afterId, limit).stream().map(row -> {
            try {
                return new TurnEvent(row.id(), EventType.valueOf(row.eventType()), row.callId(),
                        mapper.readTree(row.payload()), row.createdAt());
            }
            catch (JsonProcessingException exception) {
                throw new IllegalStateException("无法读取会话事件 JSON", exception);
            }
        }).toList();
    }
    /** 按记录 ID 精确读取，包括压缩后已退出 LLM 窗口的工具原文。 */
    public Optional<StoredEvent> find(String threadId, long id) {
        return events.find(threadId, id).stream().findFirst().map(this::toEvent);
    }

    /**
     * 兼容只按事件边界读取的调用；不把任何特定轮次的压缩记录视为当前记录。
     */
    public Optional<Compaction> latestCompaction(String threadId, long beforeEventId) {
        return latestCompaction(threadId, "", beforeEventId);
    }

    /**
     * 读数据库，拿到保存的上下文，验证过后，保存到Compaction中返回
     */
    public Optional<Compaction> latestCompaction(String threadId, String currentTurnId,
            long beforeEventId) {
        return events.latestCompaction(threadId, beforeEventId, currentTurnId).stream()
                .findFirst().map(this::toEvent).map(event -> {
                    JsonNode payload = event.payload();
                    JsonNode summary = payload.get("summary");
                    JsonNode covered = payload.get("coveredThroughId");
                    if (summary == null || !summary.isTextual() || covered == null
                            || !covered.canConvertToLong() || covered.longValue() < 0
                            || covered.longValue() >= event.id()) {
                        throw new IllegalStateException("压缩记录格式不正确: " + event.id());
                    }
                    return new Compaction(summary.textValue(), covered.longValue());
                });
    }

    /** 只取摘要未覆盖、且位于当前问题之前的原始事件。 */
    public List<StoredEvent> history(String threadId, long afterEventId, long beforeEventId) {
        return events.history(threadId, afterEventId, beforeEventId).stream().map(this::toEvent).toList();
    }

    /** 仅在摘要生成且预算检查成功后调用；旧事件不变。 */
    public long appendCompaction(String threadId, String turnId, String summary, long coveredThroughId) {
        if (summary.isBlank() || coveredThroughId < 0) {
            throw new IllegalArgumentException("压缩摘要或覆盖位置无效");
        }
        return append(threadId, turnId, EventType.COMPACTION, null,
                Map.of("summary", summary, "coveredThroughId", coveredThroughId));
    }

    /** 消息和调用统一按事件存档，payload 保存为 JSON，原始内容不因压缩而删除。 */
    private long append(String threadId, String turnId, EventType type,
            String callId, Map<String, Object> payload) {
        Long id = events.append(threadId, turnId, type.name(), callId, toJson(payload));
        if (id == null) {
            throw new IllegalStateException("写入会话事件未返回 ID");
        }
        return id;
    }

    private <T> T commitAnswer(String threadId, String turnId, long userEventId, Supplier<T> write) {
        return stopStore == null ? write.get() : stopStore.commitAnswer(threadId, turnId, userEventId, write);
    }

    // 吧从数据库拿到的数据EventRow转为StoredEvent
    private StoredEvent toEvent(EventRow row) {
        try {
            return new StoredEvent(
                    row.id(),                           // 事件编号，原样复制
                    row.turnId(),                       // 轮次编号，原样复制
                    EventType.valueOf(row.eventType()), // 字符串转枚举
                    row.callId(),                       // 调用编号，原样复制
                    mapper.readTree(row.payload()));    //  JSON 字符串转 JsonNode
        }
        catch (JsonProcessingException exception) {
            throw new IllegalStateException("无法读取会话事件 JSON", exception);
        }
    }

    private String toJson(Map<String, Object> payload) {
        try {
            return mapper.writeValueAsString(payload);
        }
        catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("无法序列化会话事件", exception);
        }
    }

    public enum EventType {
        USER_MESSAGE,       // 用户发送的消息
        ASSISTANT_MESSAGE,  // 助手给用户的回答
        TOOL_CALL,          // 准备调用工具
        TOOL_RESULT,        // 工具执行结果，包括失败
        COMPACTION,         // 历史上下文压缩记录
        LLM_CALL,           // 准备调用大模型
        LLM_RESULT          // 大模型调用结束的记录，包括失败
    }

    /** 供应商返回的用量与结束原因；各字段在供应商未提供时为 null。 */
    public record LlmUsage(String model, Integer promptTokens, Integer completionTokens,
            Integer totalTokens, String finishReason) {
    }

    /**
     *
     * @param summary 数据库取的压缩过的内容
     * @param coveredThroughId 此Id前面的已经压缩过了。
     */
    public record Compaction(String summary, long coveredThroughId) {
    }

    public record TurnEvent(long id, EventType type, String callId, JsonNode payload, OffsetDateTime createdAt) { }

    public record StoredEvent(long id, String turnId, EventType type, String callId, JsonNode payload) {
    }
}
