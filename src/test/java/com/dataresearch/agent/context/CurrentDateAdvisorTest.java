package com.dataresearch.agent.context;

import com.dataresearch.agent.config.ChatClientConfig;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CurrentDateAdvisorTest {

    // UTC 11-19 20:00 在上海已是 11-20，日期按配置的时区计算。
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-19T20:00:00Z"), ZoneId.of("Asia/Shanghai"));

    private final List<Prompt> prompts = new ArrayList<>();
    private final ChatModel model = new ChatModel() {
        @Override
        public ChatResponse call(Prompt prompt) {
            prompts.add(prompt);
            return new ChatResponse(List.of(new Generation(new AssistantMessage("ok"))));
        }
    };

    @Test
    void appendsTodayToTheEndOfTheExistingSystemMessage() {
        ChatClient client = ChatClient.builder(model).defaultAdvisors(new CurrentDateAdvisor(CLOCK)).build();

        client.prompt(new Prompt(List.of(new SystemMessage("固定规则"), new UserMessage("问题")))).call().content();

        List<Message> messages = prompts.get(0).getInstructions();
        assertEquals(2, messages.size());
        String system = assertInstanceOf(SystemMessage.class, messages.get(0)).getText();
        assertTrue(system.startsWith("固定规则\n\n今天是 2026-11-20（Asia/Shanghai）。"), system);
        assertEquals("问题", messages.get(1).getText());
    }

    @Test
    void addsASystemMessageWhenThePromptHasNone() {
        ChatClient client = ChatClient.builder(model).defaultAdvisors(new CurrentDateAdvisor(CLOCK)).build();

        client.prompt().user("问题").call().content();

        List<Message> messages = prompts.get(0).getInstructions();
        assertEquals(2, messages.size());
        assertTrue(assertInstanceOf(SystemMessage.class, messages.get(0)).getText().startsWith("今天是 2026-11-20"));
    }

    @Test
    void doesNotRepeatTheDateWhenTheSystemMessageAlreadyHasIt() {
        CurrentDateAdvisor advisor = new CurrentDateAdvisor(CLOCK);
        String once = "固定规则\n\n" + advisor.dateLine();
        ChatClient client = ChatClient.builder(model).defaultAdvisors(advisor).build();

        client.prompt(new Prompt(List.of(new SystemMessage(once), new UserMessage("问题")))).call().content();

        assertEquals(once, prompts.get(0).getInstructions().get(0).getText());
    }

    @Test
    void springCustomizerRegistersTheAdvisorOnEveryBuilder() {
        ChatClient.Builder builder = ChatClient.builder(model);
        new ChatClientConfig().currentDateCustomizer().customize(builder);

        builder.build().prompt().system("规则").user("问题").call().content();

        assertTrue(prompts.get(0).getInstructions().get(0).getText().contains("今天是 "));
    }
}