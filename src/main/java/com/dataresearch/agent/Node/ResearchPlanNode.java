package com.dataresearch.agent.Node;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.action.NodeAction;
import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.context.LlmCallRecorder;
import com.dataresearch.agent.context.ModelInputBudget;
import com.dataresearch.agent.prompt.PromptLoader;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.converter.BeanOutputConverter;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 将 DEEP 研究请求转为规模较小、可执行的研究计划。
 *
 * 计划写入图状态，供下一执行步骤使用；本节点本身不执行检索。
 */
public final class ResearchPlanNode implements NodeAction {

    private static final int MIN_TASKS = 2;
    private static final int MAX_TASKS = 4;

    private static final PromptTemplate PROMPT_TEMPLATE =
            new PromptTemplate(PromptLoader.load("research-plan"));

    private final ChatClient chatClient;
    private final LlmCallRecorder llmCalls;
    private final ModelInputBudget inputBudget;
    private final BeanOutputConverter<ResearchPlan> converter =
            new BeanOutputConverter<>(ResearchPlan.class);

    /** 兼容独立构造；研究图显式传入配置的公共预算器。 */
    public ResearchPlanNode(ChatClient.Builder chatClientBuilder, ConversationEventStore eventStore) {
        this(chatClientBuilder, eventStore, ModelInputBudget.standalone());
    }

    public ResearchPlanNode(ChatClient.Builder chatClientBuilder, ConversationEventStore eventStore,
            ModelInputBudget inputBudget) {
        this.inputBudget = inputBudget;
        this.chatClient = chatClientBuilder.build();
        this.llmCalls = new LlmCallRecorder(eventStore);
    }

    @Override
    public Map<String, Object> apply(OverAllState state) {
        String route = String.valueOf(state.value("route", ""));
        String researchMode = String.valueOf(state.value("research_mode", ""));
        if (!"DEEP".equalsIgnoreCase(researchMode)) {
            throw new IllegalStateException("ResearchPlanNode 只接受 DEEP 研究");
        }

        String question = required(state, "input");
        String searchQuery = required(state, "search_query");
        String threadId = required(state, "thread_id");
        String turnId = required(state, "turn_id");
        String prompt = PROMPT_TEMPLATE.render(Map.of(
                "question", question,
                "route", route,
                "searchQuery", searchQuery,
                "format", converter.getFormat()));

        // 模型负责拆分任务；代码负责检查字段、资料范围和依赖关系。
        ResearchPlan plan;
        try {
            inputBudget.requireUser(prompt, "ResearchPlanNode");
            plan = llmCalls.record(threadId, turnId, "ResearchPlanNode", 1,
                    chatClient.prompt().user(prompt).call(), converter::convert);
        }
        catch (RuntimeException exception) {
            return Map.of("research_plan_status", "FAILED", "research_goal", "",
                    "research_tasks", List.of(), "research_task_count", 0,
                    "execution_status", "FAILED", "execution_error", message(exception));
        }
        // 计划结构错误是业务校验失败，不能伪装成可继续执行的空计划。
        validatePlan(plan, route);
        Map<String, Object> updates = new HashMap<>();
        updates.put("research_plan_status", "READY");
        updates.put("research_goal", plan.goal().trim());
        updates.put("research_tasks", plan.tasks());
        updates.put("research_task_count", plan.tasks().size());
        return updates;
    }

    private String message(RuntimeException exception) {
        return exception.getMessage() == null ? exception.getClass().getSimpleName() : exception.getMessage();
    }

    private void validatePlan(ResearchPlan plan, String route) {
        if (plan == null || plan.goal() == null || plan.goal().isBlank()) {
            throw new IllegalStateException("研究计划缺少 goal");
        }
        if (plan.tasks() == null || plan.tasks().size() < MIN_TASKS
                || plan.tasks().size() > MAX_TASKS) {
            throw new IllegalStateException(
                    "研究计划的 tasks 数量必须在 " + MIN_TASKS + " 到 " + MAX_TASKS + " 之间");
        }

        Set<String> ids = new HashSet<>();
        boolean hasLocalSource = false;
        boolean hasWebSource = false;
        for (ResearchTask task : plan.tasks()) {
            if (task == null || task.id() == null || task.id().isBlank()
                    || task.question() == null || task.question().isBlank()
                    || task.source() == null || task.source().isBlank()
                    || task.successCriteria() == null || task.successCriteria().isBlank()) {
                throw new IllegalStateException(
                        "研究计划中的每个任务都必须有 id、question、source、dependsOn 和 successCriteria");
            }
            if (!ids.add(task.id().trim())) {
                throw new IllegalStateException("研究计划包含重复任务 id: " + task.id());
            }
            String normalizedSource = validateSource(task.source(), route);
            // 看这个有没有涉及本地网页数据
            hasLocalSource |= normalizedSource.equals("LOCAL_DATA")
                    || normalizedSource.equals("BOTH");
            hasWebSource |= normalizedSource.equals("WEB")
                    || normalizedSource.equals("BOTH");
        }
        validateRouteCoverage(route, hasLocalSource, hasWebSource);
        validateDependencies(plan.tasks(), ids);
    }

    // 验证子任务的依赖是否正确且存在
    private void validateDependencies(List<ResearchTask> tasks, Set<String> ids) {
        Map<String, List<String>> dependencies = new HashMap<>();
        for (ResearchTask task : tasks) {
            List<String> taskDependencies = task.dependsOn() == null
                    ? List.of()
                    : task.dependsOn();
            for (String dependency : taskDependencies) {
                if (dependency == null || dependency.isBlank() || !ids.contains(dependency.trim())) {
                    throw new IllegalStateException(
                            "研究任务 " + task.id() + " 依赖了不存在的任务: " + dependency);
                }
                if (task.id().trim().equals(dependency.trim())) {
                    throw new IllegalStateException("研究任务不能依赖自己: " + task.id());
                }
            }
            dependencies.put(task.id().trim(),
                    taskDependencies.stream().map(String::trim).toList());
        }

        // 沿任务依赖链检查循环，防止任务互相等待。
        Map<String, VisitState> states = new HashMap<>();
        for (String id : ids) {
            visit(id, dependencies, states);
        }
    }

    private void visit(
            String id,
            Map<String, List<String>> dependencies,
            Map<String, VisitState> states) {
        VisitState state = states.get(id);
        if (state == VisitState.DONE) {
            return;
        }
        if (state == VisitState.VISITING) {
            throw new IllegalStateException("研究计划包含循环依赖，涉及任务: " + id);
        }
        states.put(id, VisitState.VISITING);
        for (String dependency : dependencies.getOrDefault(id, List.of())) {
            visit(dependency, dependencies, states);
        }
        states.put(id, VisitState.DONE);
    }

    private enum VisitState {
        VISITING,
        DONE
    }

    private String validateSource(String source, String route) {
        String normalized = source.trim().toUpperCase(Locale.ROOT);
        if (!normalized.equals("LOCAL_DATA") && !normalized.equals("WEB")
                && !normalized.equals("BOTH")) {
            throw new IllegalStateException("研究任务包含未知 source: " + source);
        }
        if ("LOCAL_DATA".equals(route) && !"LOCAL_DATA".equals(normalized)) {
            throw new IllegalStateException("LOCAL_DATA 路线的任务不能依赖网页");
        }
        if ("WEB".equals(route) && !"WEB".equals(normalized)) {
            throw new IllegalStateException("WEB 路线的任务不能依赖本地数据");
        }
        return normalized;
    }

    private void validateRouteCoverage(String route, boolean hasLocalSource, boolean hasWebSource) {
        if ("BOTH".equalsIgnoreCase(route) && (!hasLocalSource || !hasWebSource)) {
            throw new IllegalStateException(
                    "BOTH 路线的研究计划必须同时包含本地数据和网页来源任务");
        }
    }

    private String required(OverAllState state, String key) {
        String value = String.valueOf(state.value(key, ""));
        if (value.isBlank()) {
            throw new IllegalStateException("研究计划缺少 " + key);
        }
        return value;
    }

    /**
     *
     * @param goal      // 本次深度研究的总目标
     * @param tasks     // 拆解出来的子任务列表（2~4 个）
     */
    public record ResearchPlan(String goal, List<ResearchTask> tasks) {
    }

    /**
     *
     * @param id                // 任务编号，如 "task-1"
     * @param question          // 子任务具体要检索的问题
     * @param source            // 资料源："LOCAL_DATA"、"WEB" 或 "BOTH"
     * @param dependsOn         // 依赖项：依赖哪些任务先完成（没有就为空数组 []）
     * @param successCriteria   // 验收条件：检索到什么内容大模型才算任务通过
     */
    public record ResearchTask(
            String id,
            String question,
            String source,
            List<String> dependsOn,
            String successCriteria) {
    }
}
