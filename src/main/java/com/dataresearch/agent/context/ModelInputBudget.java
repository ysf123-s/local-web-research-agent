package com.dataresearch.agent.context;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.tokenizer.JTokkitTokenCountEstimator;
import org.springframework.ai.tokenizer.TokenCountEstimator;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** 项目统一的输入预算；本地估算与供应商返回的实际 Usage 分开记录。 */
@Component
public final class ModelInputBudget {
    private final TokenCountEstimator estimator;
    private final int promptTokens;
    private final int compactionTokens;

    @Autowired
    public ModelInputBudget(
            @Value("${research.context.model-window-tokens:1050000}") int window,
            @Value("${research.context.first-tier-input-tokens:272000}") int inputCap,
            @Value("${research.context.summary-output-reserve-tokens:20000}") int outputReserve,
            @Value("${research.context.autocompact-buffer-tokens:13000}") int buffer) {
        this(window, inputCap, outputReserve, buffer, new JTokkitTokenCountEstimator());
    }

    ModelInputBudget(int window, int inputCap, int outputReserve, int buffer,
            TokenCountEstimator estimator) {
        long effective = (long) Math.min(window, inputCap) - outputReserve;
        if (window <= 0 || inputCap <= 0 || outputReserve < 0 || buffer < 0 || effective - buffer <= 0) {
            throw new IllegalArgumentException("上下文预算配置不正确");
        }
        // 这个表示输出上限
        this.promptTokens = (int) (effective - buffer);
        this.compactionTokens = (int) effective;
        this.estimator = estimator;
    }

    /** 仅供非 Spring 的独立构造使用；生产对象使用注入的配置实例。 */
    public static ModelInputBudget standalone() {
        return new ModelInputBudget(1050000, 272000, 20000, 13000);
    }

    // 返回整个token预算的上限
    public int promptTokens() { return promptTokens; }
    //
    public int compactionTokens() { return compactionTokens; }

    // 计算token
    public long estimate(Message message) {
        long tokens = (long) estimator.estimate(message.getText())
                + estimator.estimate(message.getMessageType().getValue()) + 4;
        // 工具调用参数和工具结果不在 getText() 里，要单独计入，否则工具循环会低估输入。
        if (message instanceof AssistantMessage assistant && assistant.hasToolCalls()) {
            for (AssistantMessage.ToolCall call : assistant.getToolCalls()) {
                tokens += estimator.estimate(call.name()) + estimator.estimate(call.arguments()) + 4;
            }
        }
        if (message instanceof ToolResponseMessage tools) {
            for (ToolResponseMessage.ToolResponse response : tools.getResponses()) {
                tokens += estimator.estimate(response.name()) + estimator.estimate(response.responseData()) + 4;
            }
        }
        return tokens;
    }

    public long estimate(Prompt prompt) {
        long tokens = 0;
        for (Message message : prompt.getInstructions()) tokens += estimate(message);
        return tokens;
    }

    public long userTokens(String input) { return estimate(new UserMessage(input)); }

    public void requireUser(String input, String stage) {
        require(userTokens(input), promptTokens, stage);
    }

    public void requireCompaction(Prompt prompt) {
        require(estimate(prompt), compactionTokens, "历史压缩");
    }

    /** 允许调用方传入已缓存的历史用量，避免重新扫描整段历史。 */
    public void require(long tokens, long limit, String stage) {
        if (tokens > limit) throw new Exceeded(stage + "超过模型输入预算：估算 "
                + tokens + " Token，允许 " + Math.max(0, limit) + " Token");
    }

    /** 本地超限不是供应商临时故障，重试循环必须立即结束。 */
    public static final class Exceeded extends IllegalStateException {
        public Exceeded(String message) { super(message); }
    }
}
