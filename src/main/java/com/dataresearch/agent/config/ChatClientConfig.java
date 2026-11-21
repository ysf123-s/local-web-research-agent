package com.dataresearch.agent.config;

import com.dataresearch.agent.context.CurrentDateAdvisor;
import org.springframework.ai.chat.client.ChatClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/** 所有节点都从注入的 ChatClient.Builder 创建客户端，在这里统一加上当前日期。 */
@Configuration
public class ChatClientConfig {

    @Bean
    public ChatClientCustomizer currentDateCustomizer() {
        CurrentDateAdvisor advisor = new CurrentDateAdvisor(Clock.systemDefaultZone());
        return builder -> builder.defaultAdvisors(advisor);
    }
}