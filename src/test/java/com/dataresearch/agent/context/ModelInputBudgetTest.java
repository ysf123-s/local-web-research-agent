package com.dataresearch.agent.context;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.tokenizer.TokenCountEstimator;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class ModelInputBudgetTest {
    @Test
    void preservesTheSeparateRequestAndCompactionLimits() {
        var budget = ModelInputBudget.standalone();
        assertEquals(239000, budget.promptTokens());
        assertEquals(252000, budget.compactionTokens());
        budget.require(239000, budget.promptTokens(), "普通请求");
        assertThrows(ModelInputBudget.Exceeded.class, () -> budget.require(239001, budget.promptTokens(), "普通请求"));
        budget.require(252000, budget.compactionTokens(), "压缩请求");
    }

    @Test
    void countsRolesAndMessageFramingAndRejectsNewRetryFeedback() {
        TokenCountEstimator estimator = mock(TokenCountEstimator.class);
        when(estimator.estimate(anyString())).thenAnswer(invocation -> invocation.getArgument(0, String.class).length());
        var budget = new ModelInputBudget(25, 25, 0, 0, estimator);
        var prompt = new Prompt(new SystemMessage("rule"), new UserMessage("question"));
        assertEquals(4 + 6 + 4 + 8 + 4 + 4, budget.estimate(prompt));
        budget.requireUser("question", "首次");
        assertThrows(ModelInputBudget.Exceeded.class,
                () -> budget.requireUser("question\nprevious validation error", "重试"));
    }

    @Test
    void rejectsInvalidAndOverflowingConfigurations() {
        assertThrows(IllegalArgumentException.class, () -> new ModelInputBudget(0, 100, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new ModelInputBudget(100, 100, 60, 40));
        assertThrows(IllegalArgumentException.class,
                () -> new ModelInputBudget(100, 100, Integer.MAX_VALUE, Integer.MAX_VALUE));
        assertEquals(Integer.MAX_VALUE, new ModelInputBudget(Integer.MAX_VALUE, Integer.MAX_VALUE, 0, 0).promptTokens());
    }
}
