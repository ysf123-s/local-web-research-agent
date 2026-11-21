package com.dataresearch.agent.context;

import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisor;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisorChain;
import reactor.core.publisher.Flux;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Objects;

/**
 * 模型只知道训练数据截止前的事，不知道今天是哪天，会把已发生的发布日期当成"未来"。
 * 每次调用在第一条系统消息末尾写明当前日期；放在末尾，不影响前面固定规则的前缀缓存。
 */
public final class CurrentDateAdvisor implements CallAdvisor, StreamAdvisor {

    private final Clock clock;

    public CurrentDateAdvisor(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
        return chain.nextCall(withDate(request));
    }

    @Override
    public Flux<ChatClientResponse> adviseStream(ChatClientRequest request, StreamAdvisorChain chain) {
        return chain.nextStream(withDate(request));
    }

    ChatClientRequest withDate(ChatClientRequest request) {
        String line = dateLine();
        // 没有系统消息时 augmentSystemMessage 会在开头补一条；已带日期的不重复追加。
        var prompt = request.prompt().augmentSystemMessage(system -> {
            String text = system.getText() == null ? "" : system.getText();
            if (text.contains(line)) return system;
            return system.mutate().text(text.isBlank() ? line : text + "\n\n" + line).build();
        });
        return request.mutate().prompt(prompt).build();
    }

    String dateLine() {
        return "今天是 " + LocalDate.now(clock) + "（" + clock.getZone().getId() + "）。"
                + "判断\"最新\"\"当前\"\"是否已发布\"时以这个日期为准，不要以训练数据的截止时间为准。";
    }

    @Override
    public String getName() {
        return "CurrentDateAdvisor";
    }

    @Override
    public int getOrder() {
        return 0;
    }
}