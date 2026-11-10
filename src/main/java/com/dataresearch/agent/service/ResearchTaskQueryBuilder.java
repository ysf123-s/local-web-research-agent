package com.dataresearch.agent.service;

import com.dataresearch.agent.Node.ResearchPlanNode.ResearchTask;
import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.context.LlmCallRecorder;
import com.dataresearch.agent.context.ModelInputBudget;
import com.dataresearch.agent.prompt.PromptLoader;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/** 只改写具有前置依赖的任务查询，使用简短摘录，而非前置任务的完整文档。 */
@Service
public final class ResearchTaskQueryBuilder {

    private static final int MAX_EXCERPT = 400;
    private static final PromptTemplate TEMPLATE =
            new PromptTemplate(PromptLoader.load("dependent-task-query"));

    private final ChatClient chatClient;
    private final LlmCallRecorder llmCalls;
    private final ModelInputBudget inputBudget;
    private final BeanOutputConverter<QueryResult> converter =
            new BeanOutputConverter<>(QueryResult.class);

    /** 供独立测试构造；Spring 使用下面注入配置预算的构造方法。 */
    public ResearchTaskQueryBuilder(ChatClient.Builder chatClientBuilder,
            ConversationEventStore eventStore) {
        this(chatClientBuilder, eventStore, ModelInputBudget.standalone());
    }

    @Autowired
    public ResearchTaskQueryBuilder(ChatClient.Builder chatClientBuilder, ConversationEventStore eventStore,
            ModelInputBudget inputBudget) {
        this.inputBudget = inputBudget;
        this.chatClient = chatClientBuilder.build();
        this.llmCalls = new LlmCallRecorder(eventStore);
    }

    public String build(ResearchTask task, List<ResearchTaskScheduler.ResearchFinding> predecessors,
            String threadId, String turnId) {
        // 无前置任务时不调模型，也就没有调用事件可记。
        if (predecessors.isEmpty()) {
            return task.question();
        }
        String prompt = TEMPLATE.render(Map.of(
                "question", task.question(),
                "source", task.source(),
                "predecessors", render(predecessors),
                "format", converter.getFormat()));
        inputBudget.requireUser(prompt, "ResearchTaskQueryBuilder");
        return llmCalls.record(threadId, turnId,
                "ResearchTaskQueryBuilder[" + task.id().trim() + "]", 1,
                chatClient.prompt().user(prompt).call(), output -> {
                    QueryResult result = converter.convert(output);
                    if (result == null || result.query() == null || result.query().isBlank()) {
                        throw new IllegalStateException("依赖任务没有生成有效检索词: " + task.id());
                    }
                    return result.query().trim();
                });
    }

    private String render(List<ResearchTaskScheduler.ResearchFinding> predecessors) {
        StringBuilder context = new StringBuilder();
        for (ResearchTaskScheduler.ResearchFinding finding : predecessors) {
            context.append("任务 ").append(finding.taskId()).append(": ")
                    .append(finding.question()).append('\n');
            finding.localEvidence().stream().limit(3).forEach(hit ->
                    context.append("本地证据 [").append(hit.id()).append("] ")
                            .append(hit.parentTitle()).append(": ")
                            .append(excerpt(hit.text())).append('\n'));
            finding.webEvidence().stream().filter(AiSearchService.WebSource::hasEvidence)
                    .limit(3).forEach(source ->
                    context.append("网页证据 [").append(source.evidenceId()).append("] ")
                            .append(source.title()).append(' ')
                            .append(source.url()).append(": ")
                            .append(excerpt(source.evidenceText())).append('\n'));
        }
        return context.toString();
    }

    private String excerpt(String value) {
        if (value == null) {
            return "";
        }
        String trimmed = value.strip();
        return trimmed.length() > MAX_EXCERPT ? trimmed.substring(0, MAX_EXCERPT) : trimmed;
    }

    public record QueryResult(String query) {
    }
}
