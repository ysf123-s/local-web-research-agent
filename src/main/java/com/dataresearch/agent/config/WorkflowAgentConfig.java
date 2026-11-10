package com.dataresearch.agent.config;

import com.alibaba.cloud.ai.graph.CompiledGraph;
import com.alibaba.cloud.ai.graph.CompileConfig;
import com.alibaba.cloud.ai.graph.KeyStrategy;
import com.alibaba.cloud.ai.graph.KeyStrategyFactory;
import com.alibaba.cloud.ai.graph.StateGraph;
import com.alibaba.cloud.ai.graph.checkpoint.config.SaverConfig;
import com.alibaba.cloud.ai.graph.checkpoint.savers.postgresql.CreateOption;
import com.alibaba.cloud.ai.graph.checkpoint.savers.postgresql.PostgresSaver;
import com.dataresearch.agent.Node.EntryNode;
import com.dataresearch.agent.Node.EvidenceGateNode;
import com.dataresearch.agent.Node.FinalAnswerNode;
import com.dataresearch.agent.Node.LocalRetrievalNode;
import com.dataresearch.agent.Node.ResearchPlanNode;
import com.dataresearch.agent.Node.ResearchTaskSchedulerNode;
import com.dataresearch.agent.Node.WebResearchNode;
import com.dataresearch.agent.Node.WebSourceCheckNode;
import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.context.WorkingContext;
import com.dataresearch.agent.context.ModelInputBudget;
import com.dataresearch.agent.service.AiSearchService;
import com.dataresearch.agent.service.HybridRetrievalService;
import com.dataresearch.agent.service.ResearchTaskScheduler;
import com.dataresearch.agent.service.ResearchStopStore;
import com.dataresearch.agent.service.WebSourceCheckService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;

import static com.alibaba.cloud.ai.graph.StateGraph.END;
import static com.alibaba.cloud.ai.graph.StateGraph.START;
import static com.alibaba.cloud.ai.graph.action.AsyncEdgeAction.edge_async;
import static com.alibaba.cloud.ai.graph.action.AsyncNodeAction.node_async;

/** 组装研究图：入口分类 → 检索或任务执行 → 证据判断 → 最终回答。 */
@Configuration
public class WorkflowAgentConfig {

    @Bean
    public CompiledGraph researchGraph(
            ChatClient.Builder chatClientBuilder,
            DataSource dataSource,
            WorkingContext workingContext,
            ModelInputBudget inputBudget,
            ConversationEventStore eventStore,
            HybridRetrievalService retrievalService,
            AiSearchService aiSearchService,
            WebSourceCheckService sourceCheckService,
            ResearchTaskScheduler taskScheduler,
            ResearchStopStore stopStore,
            ObjectMapper objectMapper,
            @Value("${research.execution.max-llm-attempts:2}") int maxLlmAttempts) throws Exception {
        // 图仅传递本次调用的输入与节点结果；上下文由独立的事件档案管理。
        KeyStrategyFactory keyStrategyFactory = KeyStrategy.builder()
                .defaultStrategy(KeyStrategy.REPLACE)
                .build();

        PostgresSaver postgresSaver = PostgresSaver.builder()
                .datasource(dataSource)
                .createOption(CreateOption.CREATE_IF_NOT_EXISTS)
                .createTables(true)
                .build();
        // 将 PostgreSQL Checkpoint 保存器注册到图的编译配置中。
        CompileConfig compileConfig = CompileConfig.builder()
                .saverConfig(SaverConfig.builder()
                        .register(postgresSaver)
                        .build())
                .build();

        // 入口分类完成后，由路由决定是否需要检索本地资料。
        // Spring AI Alibaba 将节点返回的字段合并到图状态，再按条件边选择下一节点。
        return new StateGraph(keyStrategyFactory)
                .addNode("entry", node_async(stopStore.guard(new EntryNode(
                        chatClientBuilder,
                        workingContext,
                        eventStore))))
                .addNode("local_retrieval", node_async(stopStore.guard(
                        new LocalRetrievalNode(
                                retrievalService,
                                eventStore))))
                .addNode("web_research", node_async(stopStore.guard(
                        new WebResearchNode(aiSearchService, eventStore))))
                .addNode("web_source_check", node_async(stopStore.guard(new WebSourceCheckNode(
                        sourceCheckService, eventStore, objectMapper))))
                .addNode("research_plan", node_async(stopStore.guard(new ResearchPlanNode(chatClientBuilder, eventStore, inputBudget))))
                .addNode("research_tasks", node_async(stopStore.guard(new ResearchTaskSchedulerNode(
                        taskScheduler, objectMapper))))
                .addNode("evidence_gate", node_async(stopStore.guard(new EvidenceGateNode(
                        chatClientBuilder, objectMapper, maxLlmAttempts, sourceCheckService, eventStore, inputBudget))))
                .addNode("final_answer", node_async(stopStore.guard(new FinalAnswerNode(
                        chatClientBuilder,
                        workingContext,
                        eventStore,
                        objectMapper))))
                .addEdge(START, "entry")
                // DIRECT 直接结束；普通研究进入检索，DEEP 研究先拆成任务计划。
                .addConditionalEdges("entry", edge_async(this::entryTarget),
                        java.util.Map.of(
                                "DIRECT", END,
                                "LOCAL_DATA", "local_retrieval",
                                "BOTH", "local_retrieval",
                                "WEB", "web_research",
                                "LOCAL_DATA_DEEP", "research_plan",
                                "BOTH_DEEP", "research_plan",
                                "WEB_DEEP", "research_plan"))
                .addConditionalEdges("research_plan", edge_async(this::planTarget),
                        java.util.Map.of("READY", "research_tasks", "FAILED", "final_answer"))
                .addConditionalEdges("research_tasks", edge_async(state ->
                                "FAILED".equals(state.value("execution_status", "RUNNING"))
                                        ? "FAILED" : "OK"),
                        java.util.Map.of("OK", "evidence_gate", "FAILED", "final_answer"))
                .addConditionalEdges("local_retrieval", edge_async(state -> state.value("route", "")),
                        java.util.Map.of(
                                "LOCAL_DATA", "evidence_gate",
                                "BOTH", "web_research"))
                .addEdge("web_research", "evidence_gate")
                .addConditionalEdges("evidence_gate", edge_async(state -> state.value("evidence_next", "FINAL")),
                        java.util.Map.of(
                                "RESEARCH_AGAIN", "web_research",
                                "CHECK_SOURCES", "web_source_check",
                                "REPAIR_TASKS", "research_tasks",
                                "FINAL", "final_answer"))
                .addEdge("web_source_check", "evidence_gate")
                .addEdge("final_answer", END)
                .compile(compileConfig);
    }

    private String entryTarget(com.alibaba.cloud.ai.graph.OverAllState state) {
        String route = String.valueOf(state.value("route", ""));
        String mode = String.valueOf(state.value("research_mode", ""));
        return "DEEP".equalsIgnoreCase(mode) && !"DIRECT".equals(route)
                ? route.toUpperCase(java.util.Locale.ROOT) + "_DEEP"
                : route.toUpperCase(java.util.Locale.ROOT);
    }

    private String planTarget(com.alibaba.cloud.ai.graph.OverAllState state) {
        return "READY".equals(state.value("research_plan_status", "FAILED"))
                ? "READY" : "FAILED";
    }
}
