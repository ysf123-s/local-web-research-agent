package com.dataresearch.agent.context;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

class ModelInputBudgetToolMessageTest {

    private final ModelInputBudget budget = ModelInputBudget.standalone();

    @Test
    void countsToolCallArgumentsThatAreNotPartOfTheMessageText() {
        var empty = AssistantMessage.builder().content("").build();
        var withCall = AssistantMessage.builder().content("").toolCalls(List.of(new AssistantMessage.ToolCall(
                "c1", "function", "search_web", "{\"query\":\"pgvector HNSW index build parameters\"}"))).build();

        assertTrue(budget.estimate(withCall) > budget.estimate(empty) + 8);
    }

    @Test
    void countsToolResponsePayloads() {
        String payload = "{\"results\":[{\"evidenceId\":\"W-1\",\"text\":\"" + "资料正文 ".repeat(200) + "\"}]}";
        var small = ToolResponseMessage.builder().responses(List.of(
                new ToolResponseMessage.ToolResponse("c1", "search_web", "{}"))).build();
        var large = ToolResponseMessage.builder().responses(List.of(
                new ToolResponseMessage.ToolResponse("c1", "search_web", payload))).build();

        assertTrue(budget.estimate(large) > budget.estimate(small) + 200);
    }
}