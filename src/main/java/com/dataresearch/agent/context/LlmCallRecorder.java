package com.dataresearch.agent.context;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.metadata.ChatGenerationMetadata;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;

import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * 把一次模型调用包成 LLM_CALL / LLM_RESULT 事件对，与工具调用一样挂在已有的 turn_id 上。
 * 记录耗时、供应商 Token 与结束原因，这样才能把"输出顶到上限被截断"与"模型真的答错"分开。
 * 无状态，由持有事件存储的调用点直接构造，不走容器注入。
 */
public final class LlmCallRecorder {

    private static final String OUTCOME_OK = "OK";
    private static final String OUTCOME_CALL_FAILED = "CALL_FAILED";
    private static final String OUTCOME_PARSE_FAILED = "PARSE_FAILED";

    private final ConversationEventStore eventStore;

    public LlmCallRecorder(ConversationEventStore eventStore) {
        this.eventStore = eventStore;
    }

    /**
     * 执行一次模型调用并解析返回文本，异常原样抛出，调用方的重试与降级逻辑不变。
     * parser 放在计时区间内，是因为结构化输出被截断时异常出在解析这一步；
     * 只有把解析失败与同一次调用的 finishReason、Token 记在一起，才能判断是截断还是模型答错。
     */
    public <T> T record(String threadId, String turnId, String stage, int attempt,
            ChatClient.CallResponseSpec spec, Function<String, T> parser) {
        return recordResponse(threadId, turnId, stage, attempt, spec, response -> parser.apply(text(response)));
    }

    /** 工具调用循环需要完整响应里的 tool_calls，记录方式与 record 相同。 */
    public ChatResponse recordResponse(String threadId, String turnId, String stage, int attempt,
            ChatClient.CallResponseSpec spec) {
        return recordResponse(threadId, turnId, stage, attempt, spec, Function.identity());
    }

    private <T> T recordResponse(String threadId, String turnId, String stage, int attempt,
            ChatClient.CallResponseSpec spec, Function<ChatResponse, T> parser) {
        String callId = UUID.randomUUID().toString();
        // 存档
        eventStore.appendLlmCall(threadId, turnId, callId, stage, attempt);
        long startNanos = System.nanoTime();
        ChatResponse response;
        try {
            response = spec.chatResponse();
        }
        catch (RuntimeException exception) {
            // 写入数据库
            append(threadId, turnId, callId, OUTCOME_CALL_FAILED, startNanos, null, exception);
            throw exception;
        }
        try {
            T parsed = parser.apply(response);
            // 写入数据库
            append(threadId, turnId, callId, OUTCOME_OK, startNanos, response, null);
            return parsed;
        }
        catch (RuntimeException exception) {
            append(threadId, turnId, callId, OUTCOME_PARSE_FAILED, startNanos, response, exception);
            throw exception;
        }
    }

    private void append(String threadId, String turnId, String callId, String outcome,
            long startNanos, ChatResponse response, RuntimeException failure) {
        eventStore.appendLlmResult(threadId, turnId, callId, outcome,
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos),
                usage(response), failure == null ? null : message(failure));
    }

    // 防空指针，去出内容
    private String text(ChatResponse response) {
        Generation generation = response == null ? null : response.getResult();
        return generation == null || generation.getOutput() == null
                ? null : generation.getOutput().getText();
    }

    /** 供应商不返回用量时各字段留空，不用本地估算值冒充。 */
    private ConversationEventStore.LlmUsage usage(ChatResponse response) {
        if (response == null) {
            return null;
        }
        ChatResponseMetadata metadata = response.getMetadata();
        Usage usage = metadata == null ? null : metadata.getUsage();
        Generation generation = response.getResult();
        ChatGenerationMetadata generationMetadata = generation == null ? null : generation.getMetadata();
        return new ConversationEventStore.LlmUsage(
                metadata == null ? null : metadata.getModel(),
                usage == null ? null : usage.getPromptTokens(),
                usage == null ? null : usage.getCompletionTokens(),
                usage == null ? null : usage.getTotalTokens(),
                generationMetadata == null ? null : generationMetadata.getFinishReason());
    }

    private String message(RuntimeException exception) {
        String detail = exception.getMessage();
        return exception.getClass().getSimpleName() + (detail == null ? "" : ": " + detail);
    }
}
