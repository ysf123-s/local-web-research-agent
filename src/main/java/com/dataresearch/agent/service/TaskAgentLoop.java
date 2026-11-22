package com.dataresearch.agent.service;

import com.dataresearch.agent.Node.ResearchPlanNode.ResearchTask;
import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.context.LlmCallRecorder;
import com.dataresearch.agent.context.ModelInputBudget;
import com.dataresearch.agent.prompt.PromptLoader;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.model.tool.ToolExecutionResult;
import org.springframework.ai.tool.execution.DefaultToolExecutionExceptionProcessor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * agent 模式的子任务执行：模型通过 Function Calling 自主选择检索、换词和读页。
 * 关闭 Spring AI 的自动工具执行，由这里驱动循环，便于逐步检查停止标记、步数上限和共享工具额度，
 * 并把每次模型调用记录到事件档案。循环结束后仍由调度器的任务验收判断证据是否满足完成标准。
 */
@Service
public final class TaskAgentLoop {

    static final String STAGE = "TaskAgentLoop";
    private static final PromptTemplate SYSTEM_TEMPLATE = new PromptTemplate(PromptLoader.load("task-agent"));
    private static final PromptTemplate INPUT_TEMPLATE = new PromptTemplate(PromptLoader.load("task-agent-input"));

    private final ChatClient chatClient;
    private final ToolCallingManager toolCallingManager;
    private final HybridRetrievalService retrievalService;
    private final AiSearchService aiSearchService;
    private final WebSourceCheckService sourceCheckService;
    private final ConversationEventStore eventStore;
    private final ResearchStopStore stopStore;
    private final ModelInputBudget inputBudget;
    private final LlmCallRecorder llmCalls;
    private final SkillRegistry skills;
    private final int maxSteps;
    private final int maxPagesPerTask;

    @Autowired
    public TaskAgentLoop(ChatClient.Builder chatClientBuilder, HybridRetrievalService retrievalService,
            AiSearchService aiSearchService, WebSourceCheckService sourceCheckService,
            ConversationEventStore eventStore, ResearchStopStore stopStore, ModelInputBudget inputBudget,
            SkillRegistry skills,
            @Value("${research.agent.max-steps:4}") int maxSteps,
            @Value("${research.agent.max-pages-per-task:2}") int maxPagesPerTask) {
        if (maxSteps < 1 || maxSteps > 12) {
            throw new IllegalArgumentException("research.agent.max-steps 必须在 1 到 12 之间");
        }
        if (maxPagesPerTask < 0 || maxPagesPerTask > 5) {
            throw new IllegalArgumentException("research.agent.max-pages-per-task 必须在 0 到 5 之间");
        }
        this.chatClient = chatClientBuilder.build();
        // 工具方法自己处理检索失败并返回错误说明；其余异常（停止、数据库故障）必须原样抛出，不能转成文本交给模型。
        this.toolCallingManager = ToolCallingManager.builder()
                .toolExecutionExceptionProcessor(DefaultToolExecutionExceptionProcessor.builder()
                        .rethrowExceptions(List.of(ResearchStopStore.Stopped.class,
                                ResearchTaskProgressStore.PersistenceFailure.class))
                        .alwaysThrow(true).build())
                .build();
        this.retrievalService = retrievalService;
        this.aiSearchService = aiSearchService;
        this.sourceCheckService = sourceCheckService;
        this.eventStore = eventStore;
        this.stopStore = stopStore;
        this.inputBudget = inputBudget;
        this.llmCalls = new LlmCallRecorder(eventStore);
        this.skills = skills;
        this.maxSteps = maxSteps;
        this.maxPagesPerTask = maxPagesPerTask;
    }

    ResearchTaskScheduler.ResearchFinding run(ResearchTask task, String query, String threadId, String turnId,
            ResearchTaskScheduler.ToolCallBudget budget, ResearchTaskScheduler.TaskCallCounts callCounts) {
        String source = task.source().trim().toUpperCase(Locale.ROOT);
        String hint = query == null || query.isBlank() ? task.question() : query.trim();
        TaskToolbox toolbox = new TaskToolbox(task, source, threadId, turnId, retrievalService, aiSearchService,
                sourceCheckService, eventStore, stopStore, budget, callCounts, maxPagesPerTask, skills, hint);
        ToolCallingChatOptions options = ToolCallingChatOptions.builder()
                .toolCallbacks(toolbox.callbacks())
                .internalToolExecutionEnabled(false)
                .build();
        List<Message> messages = new ArrayList<>(List.of(
                new SystemMessage(SYSTEM_TEMPLATE.render(Map.of(
                        "toolGuide", toolGuide(source), "skillGuide", skillGuide(), "maxSteps", maxSteps))),
                new UserMessage(INPUT_TEMPLATE.render(Map.of(
                        "taskId", task.id().trim(),
                        "question", task.question(),
                        "successCriteria", task.successCriteria() == null ? "" : task.successCriteria(),
                        "source", source,
                        "queryHint", hint)))));

        String closingNote = "";
        for (int step = 1; step <= maxSteps && !toolbox.budgetExhausted(); step++) {
            checkStop(threadId, turnId);
            Prompt prompt = new Prompt(messages, options);
            ChatResponse response;
            try {
                inputBudget.require(inputBudget.estimate(prompt), inputBudget.promptTokens(), STAGE);
                response = llmCalls.recordResponse(threadId, turnId, STAGE, step, chatClient.prompt(prompt).call());
            }
            catch (ResearchStopStore.Stopped | ResearchTaskProgressStore.PersistenceFailure exception) {
                throw exception;
            }
            catch (RuntimeException exception) {
                // 模型调用失败或输入超预算时保留已收集的证据，交给下面的必需通道兜底和后续验收。
                toolbox.recordError("工具循环第 " + step + " 步模型调用失败: " + message(exception));
                break;
            }
            checkStop(threadId, turnId);
            if (response == null || !response.hasToolCalls()) {
                closingNote = response == null || response.getResult() == null
                        || response.getResult().getOutput() == null ? ""
                        : String.valueOf(response.getResult().getOutput().getText());
                break;
            }
            ToolExecutionResult result = toolCallingManager.executeToolCalls(prompt, response);
            messages = new ArrayList<>(result.conversationHistory());
        }
        checkStop(threadId, turnId);
        toolbox.ensureRequiredChannels(hint);
        // 结束说明只用于排序：点名的证据排到最前，验收按顺序取资料时先看到它们；说明本身不是证据。
        toolbox.prioritize(closingNote);
        return toolbox.finding();
    }

    private String toolGuide(String source) {
        String local = "- search_local：检索用户本地资料（向量与关键词混合检索），结果带 id。";
        String web = "- search_web：搜索公开网页，结果片段带 evidenceId。\n"
                + "- read_page：读取 search_web 结果中出现过的网址正文，本任务最多读 " + maxPagesPerTask + " 页。";
        return switch (source) {
            case "LOCAL_DATA" -> local + "\n本任务只能使用本地资料。";
            case "WEB" -> web;
            case "BOTH" -> local + "\n" + web + "\n本任务需要本地和网页两类资料，两类都要检索。";
            default -> throw new IllegalArgumentException("未知研究来源: " + source);
        };
    }

    /** 渐进式披露：只列出技巧名称和用途，正文由模型按需调用 read_skill 读取。 */
    private String skillGuide() {
        if (skills == null || skills.isEmpty()) return "";
        return "# 可用技巧（Skills）\n"
                + "下面只列出技巧名称和用途。需要时先调用 read_skill 读取完整说明，再按说明执行；"
                + "与当前子任务无关的技巧不要读取。\n"
                + skills.catalog();
    }

    private void checkStop(String threadId, String turnId) {
        if (stopStore != null) stopStore.check(threadId, turnId);
    }

    private static String message(RuntimeException exception) {
        return exception.getMessage() == null || exception.getMessage().isBlank()
                ? exception.getClass().getSimpleName() : exception.getMessage();
    }
}