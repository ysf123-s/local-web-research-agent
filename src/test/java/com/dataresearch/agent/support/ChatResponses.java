package com.dataresearch.agent.support;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;

import java.util.List;

/**
 * 给单元测试造 ChatResponse 打桩值。
 * 生产代码走 chatResponse() 而不是 content()，因为要顺带取 Token 与 finishReason；
 * 测试这边用真对象而不是 mock，免得每个桩都要再补一层 getResult/getOutput。
 */
public final class ChatResponses {

    private ChatResponses() {
    }

    /** 只有正文、没有用量元数据的返回，对应供应商没回 usage 的情况。 */
    public static ChatResponse of(String text) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
    }

    public static ChatResponse[] of(String... texts) {
        ChatResponse[] responses = new ChatResponse[texts.length];
        for (int i = 0; i < texts.length; i++) {
            responses[i] = of(texts[i]);
        }
        return responses;
    }
}
