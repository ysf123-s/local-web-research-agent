package com.dataresearch.agent.support;

import com.dataresearch.agent.context.ModelInputBudget;
import com.dataresearch.agent.context.WorkingContext;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.function.LongFunction;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;

/** 节点隔离测试仍执行真实的证据选取回调；历史恢复由 WorkingContext 的测试覆盖。 */
public final class BudgetedPrompts {
    private BudgetedPrompts() { }

    public static void withoutHistory(WorkingContext context) {
        ModelInputBudget budget = ModelInputBudget.standalone();
        when(context.inputBudget()).thenReturn(budget);
        when(context.prepareBounded(anyString(), anyString(), anyLong(), anyString(), any()))
                .thenAnswer(invocation -> {
                    var system = new SystemMessage(invocation.getArgument(3, String.class));
                    LongFunction<String> input = invocation.getArgument(4);
                    var prompt = new Prompt(system, new UserMessage(input.apply(
                            budget.promptTokens() - budget.estimate(system))));
                    budget.require(budget.estimate(prompt), budget.promptTokens(), "测试请求");
                    return prompt;
                });
    }
}
