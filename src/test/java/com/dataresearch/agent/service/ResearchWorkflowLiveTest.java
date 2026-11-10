package com.dataresearch.agent.service;

import com.alibaba.cloud.ai.graph.CompileConfig;
import com.alibaba.cloud.ai.graph.KeyStrategy;
import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.StateGraph;
import com.alibaba.cloud.ai.graph.checkpoint.config.SaverConfig;
import com.alibaba.cloud.ai.graph.checkpoint.savers.postgresql.CreateOption;
import com.alibaba.cloud.ai.graph.checkpoint.savers.postgresql.PostgresSaver;
import com.dataresearch.agent.DataResearchAgentApplication;
import com.dataresearch.agent.Node.EvidenceGateNode;
import com.dataresearch.agent.Node.FinalAnswerNode;
import com.dataresearch.agent.Node.ResearchPlanNode.ResearchTask;
import com.dataresearch.agent.Node.ResearchTaskSchedulerNode;
import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.context.WorkingContext;
import com.dataresearch.agent.controller.ResearchController;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.ai.model.openai.autoconfigure.OpenAiAudioSpeechAutoConfiguration;
import org.springframework.ai.model.openai.autoconfigure.OpenAiAudioTranscriptionAutoConfiguration;
import org.springframework.ai.model.openai.autoconfigure.OpenAiImageAutoConfiguration;
import org.springframework.ai.model.openai.autoconfigure.OpenAiModerationAutoConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static com.alibaba.cloud.ai.graph.StateGraph.END;
import static com.alibaba.cloud.ai.graph.StateGraph.START;
import static com.alibaba.cloud.ai.graph.action.AsyncEdgeAction.edge_async;
import static com.alibaba.cloud.ai.graph.action.AsyncNodeAction.node_async;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/** 需显式启用：使用 application.yml 中的凭据和真实 PostgreSQL；修复场景还会调用真实模型。 */
@EnabledIfEnvironmentVariable(named = "RESEARCH_LIVE_VERIFY", matches = "true")
class ResearchWorkflowLiveTest {

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void entryHttpFailureIsRecordedAndReturnedAsFailed() throws Exception {
        verifyHttpFailure(false);
    }

    @Test
    @Timeout(value = 90, unit = TimeUnit.SECONDS)
    void evidenceHttpFailureRemainsPartialAfterFinalAnswer() throws Exception {
        verifyHttpFailure(true);
    }

    private void verifyHttpFailure(boolean failEvidence) throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        AtomicInteger rejected = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String request = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            int status = 401;
            String body = """
                    {"error":{"message":"Injected HTTP 401 for validation","type":"invalid_api_key"}}
                    """;
            if (failEvidence && request.contains("入口分类器")) {
                status = 200;
                body = chatResponse(mapper, """
                        {"route":"LOCAL_DATA","researchMode":"SIMPLE","answer":"",
                         "searchQuery":"ops-manual 最大工具调用次数"}
                        """);
            }
            else if (failEvidence && request.contains("最终回答节点")) {
                status = 200;
                body = chatResponse(mapper, """
                        {"claims":[],"unresolved":"证据判断模型请求失败，无法完成此次核实。"}
                        """);
            }
            else {
                rejected.incrementAndGet();
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        String thread = "verify-http-failure-" + UUID.randomUUID();
        try (ConfigurableApplicationContext context = start(
                "--spring.ai.openai.chat.base-url=http://127.0.0.1:" + server.getAddress().getPort(),
                "--spring.ai.openai.chat.api-key=validation-placeholder")) {
            Map<String, Object> response = context.getBean(ResearchController.class).ask(
                    "根据本地 ops-manual 核实最大工具调用次数。", thread);
            List<JsonNode> events = events(context, thread);
            report(context, failEvidence ? "evidence-http-failure" : "entry-http-failure", thread,
                    Map.of("response", response, "rejectedRequests", rejected.get()));
            assertPaired(events);
            List<JsonNode> failures = events.stream()
                    .filter(event -> "LLM_RESULT".equals(event.path("event_type").asText()))
                    .filter(event -> "CALL_FAILED".equals(event.path("payload").path("outcome").asText()))
                    .toList();
            assertEquals(failEvidence ? 2 : 1, failures.size());
            assertEquals(failEvidence ? 2 : 1, rejected.get());
            for (JsonNode failure : failures) {
                assertTrue(failure.path("payload").path("error").asText().contains("401"));
                assertTrue(failure.path("payload").path("durationMillis").asLong() >= 0);
                assertFalse(failure.path("payload").has("promptTokens"));
            }
            if (failEvidence) {
                assertEquals("PARTIAL", response.get("execution_status"), response.toString());
                assertTrue(response.get("execution_error").toString().contains("证据判断"));
                assertTrue(response.get("answer").toString().contains("未能确认"));
                assertEquals(0, response.get("answer_unsupported_claims"));
            }
            else {
                assertEquals("FAILED", response.get("execution_status"));
                assertEquals("", response.get("answer"));
                assertEquals(3, events.size());
            }
        }
        finally {
            server.stop(0);
        }
    }

    @Test
    @Timeout(value = 8, unit = TimeUnit.MINUTES)
    void repairRestoresBlockedTaskAndKeepsSupportedTaskThroughPostgresCheckpoints() throws Exception {
        // 采用生产环境等待结果的策略；@Timeout 仅用于限制本次测试的执行时长。
        try (ConfigurableApplicationContext context = start()) {
            JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);
            assertTrue(jdbc.queryForObject("""
                    SELECT count(*) FROM vector_store
                    WHERE metadata->>'sourceId' = 'ops-manual' AND content LIKE '%0.42%'
                    """, Integer.class) > 0, "Requires the existing fictional ops-manual fixture");
            ObjectMapper mapper = context.getBean(ObjectMapper.class);
            var retrieval = spy(context.getBean(HybridRetrievalService.class));
            String missingQuery = "ops-manual 内部运行指标 每轮深度研究的单轮成本上限是多少元？";
            String keepQuery = "ops-manual 内部运行指标 每轮深度研究平均消耗多少次工具调用？";
            AtomicInteger injectedEmptyResults = new AtomicInteger();
            doAnswer(invocation -> {
                if (missingQuery.equals(invocation.getArgument(0))) {
                    injectedEmptyResults.incrementAndGet();
                    return new HybridRetrievalService.RetrievalResult(List.of(), Map.of());
                }
                return invocation.callRealMethod();
            }).when(retrieval).search(anyString());
            var environment = context.getEnvironment();
            var scheduler = new ResearchTaskScheduler(retrieval, context.getBean(AiSearchService.class),
                    context.getBean(ResearchTaskQueryBuilder.class), context.getBean(ConversationEventStore.class),
                    context.getBean(ResearchTaskEvidenceEvaluator.class),
                    environment.getProperty("research.execution.max-concurrency", Integer.class, 3),
                    environment.getProperty("research.execution.max-task-retries", Integer.class, 1),
                    environment.getProperty("research.execution.max-tool-calls", Integer.class, 12),
                    context.getBean(WebSourceCheckService.class));
            String thread = "verify-repair-live-" + UUID.randomUUID();
            String turn = UUID.randomUUID().toString();
            List<JsonNode> rounds = new CopyOnWriteArrayList<>();
            List<JsonNode> decisions = new CopyOnWriteArrayList<>();
            try {
                var builder = context.getBean(ChatClient.Builder.class);
                var eventStore = context.getBean(ConversationEventStore.class);
                var taskNode = new ResearchTaskSchedulerNode(scheduler, mapper);
                var gate = new EvidenceGateNode(builder, mapper,
                        environment.getProperty("research.execution.max-llm-attempts", Integer.class, 2),
                        context.getBean(WebSourceCheckService.class), eventStore);
                var answerNode = new FinalAnswerNode(builder, context.getBean(WorkingContext.class),
                        eventStore, mapper);
                var saver = PostgresSaver.builder().datasource(context.getBean(DataSource.class))
                        .createOption(CreateOption.CREATE_IF_NOT_EXISTS).createTables(true).build();
                var compile = CompileConfig.builder().saverConfig(SaverConfig.builder().register(saver).build())
                        .build();
                // 使用生产环境的修复子图；本测试中的入口和规划阶段采用固定研究计划。
                var graph = new StateGraph(KeyStrategy.builder().defaultStrategy(KeyStrategy.REPLACE).build())
                        .addNode("research_tasks", node_async(state -> {
                            var updates = taskNode.apply(state);
                            rounds.add(mapper.valueToTree(updates));
                            return updates;
                        }))
                        .addNode("evidence_gate", node_async(state -> {
                            var updates = gate.apply(state);
                            decisions.add(mapper.valueToTree(updates));
                            return updates;
                        }))
                        .addNode("final_answer", node_async(answerNode))
                        .addEdge(START, "research_tasks")
                        .addConditionalEdges("research_tasks", edge_async(state ->
                                        "FAILED".equals(state.value("execution_status", "RUNNING")) ? "FAILED" : "OK"),
                                Map.of("OK", "evidence_gate", "FAILED", "final_answer"))
                        .addConditionalEdges("evidence_gate", edge_async(state -> state.value("evidence_next", "FINAL")),
                                Map.of("REPAIR_TASKS", "research_tasks", "FINAL", "final_answer"))
                        .addEdge("final_answer", END).compile(compile);
                var tasks = List.of(new ResearchTask("T1", missingQuery, "LOCAL_DATA", List.of(),
                                "找到虚构项目每轮深度研究的单轮成本上限金额"),
                        new ResearchTask("T2", "ops-manual 故障超过多少分钟未恢复需要上报？", "LOCAL_DATA",
                                List.of("T1"), "找到故障上报阈值的具体分钟数"),
                        new ResearchTask("T3", keepQuery, "LOCAL_DATA", List.of(), "找到每轮深度研究平均工具调用次数"));
                String question = "根据本地 ops-manual 虚构手册，先核实每轮深度研究的单轮成本上限，"
                        + "确认后再查询故障上报阈值，同时查明每轮深度研究平均工具调用次数，三条分别附证据。";
                Map<String, Object> input = new LinkedHashMap<>();
                input.put("input", question);
                input.put("thread_id", thread);
                input.put("turn_id", turn);
                input.put("current_user_event_id", eventStore.appendUser(thread, turn, question));
                input.put("route", "LOCAL_DATA");
                input.put("research_mode", "DEEP");
                input.put("research_tasks", tasks);
                input.put("research_plan_status", "READY");
                input.put("execution_status", "RUNNING");
                input.put("research_repair_attempts", 0);
                var result = graph.invokeAndGetOutput(input,
                        com.alibaba.cloud.ai.graph.RunnableConfig.builder().threadId(thread).build())
                        .orElseThrow().state().data();
                report(context, "repair", thread, Map.of("result", result, "rounds", rounds,
                        "decisions", decisions, "injectedEmptyResults", injectedEmptyResults.get(),
                        "taskWaitPolicy", "WAIT_FOR_RESULT_OR_ERROR"));
                assertTrue(injectedEmptyResults.get() >= 1);
                assertEquals(2, rounds.size(), rounds.toString());
                assertEquals("INSUFFICIENT", finding(rounds.get(0), "T1").path("evidenceStatus").asText());
                assertEquals("SKIPPED", finding(rounds.get(0), "T2").path("status").asText());
                assertEquals("SUPPORTED", finding(rounds.get(0), "T3").path("evidenceStatus").asText());
                assertEquals(finding(rounds.get(0), "T3"), finding(rounds.get(1), "T3"));
                verify(retrieval, times(1)).search(keepQuery);
                assertEquals(1, result.get("research_repair_attempts"));
                assertEquals(3, result.get("research_tasks_supported"), result.toString());
                assertEquals(0, result.get("research_tasks_unresolved"));
                assertEquals("SUCCESS", result.get("execution_status"));
                assertEquals("REPAIR_TASKS", decisions.get(0).path("evidence_next").asText());
                assertEquals("FINAL", decisions.get(1).path("evidence_next").asText());
                assertEquals(0, result.get("answer_invalid_citations"));
                assertEquals(0, result.get("answer_unsupported_claims"));
                assertEquals(0, result.get("answer_mismatched_citations"));
                String answer = result.get("answer").toString();
                assertTrue(answer.contains("0.42") && answer.contains("25") && answer.contains("7"), answer);
                List<JsonNode> observed = events(context, thread);
                assertPaired(observed);
                assertEquals(((Number) result.get("tool_call_count")).intValue(), observed.stream()
                        .filter(event -> "TOOL_CALL".equals(event.path("event_type").asText())).count());
                assertTrue(jdbc.queryForObject("""
                        SELECT count(*) FROM graphcheckpoint c JOIN graphthread t USING(thread_id)
                        WHERE t.thread_name = ?
                        """, Integer.class, thread) >= 5);
            }
            finally {
                scheduler.shutdown();
            }
        }
    }

    @Test
    @Timeout(value = 6, unit = TimeUnit.MINUTES)
    void distinguishesCostLimitFromUnsupportedCachedEstimate() throws Exception {
        try (ConfigurableApplicationContext context = start()) {
            List<HybridRetrievalService.RetrievalHit> hits = context.getBean(HybridRetrievalService.class)
                    .search("ops-manual 内部运行指标 单轮成本上限")
                    .hits().stream().filter(hit -> "ops-manual:parent:4:child:0".equals(hit.id())).toList();
            assertEquals(1, hits.size(), "Requires the existing fictional ops-manual cost evidence");
            assertTrue(hits.get(0).text().contains("上限") && hits.get(0).text().contains("0.42"));
            assertFalse(hits.get(0).text().contains("缓存"));
            List<ResearchTaskScheduler.ResearchFinding> tasks = List.of(
                    premiseFinding("LIMIT", "本地 ops-manual 每轮深度研究的单轮成本上限是多少元？",
                            "找到每轮深度研究的单轮成本上限金额", hits),
                    premiseFinding("CACHE", "本地 ops-manual 每轮深度研究按缓存成本估算是多少元？",
                            "找到每轮深度研究按缓存成本估算的金额", hits));
            var store = context.getBean(ConversationEventStore.class);
            String evaluationThread = "verify-premise-evaluation-" + UUID.randomUUID();
            String evaluationTurn = UUID.randomUUID().toString();
            store.appendUser(evaluationThread, evaluationTurn, "比较成本上限与缓存成本估算的证据条件");
            var evaluations = context.getBean(ResearchTaskEvidenceEvaluator.class)
                    .evaluate(tasks, evaluationThread, evaluationTurn);
            report(context, "premise-evaluation", evaluationThread,
                    Map.of("tasks", tasks, "evaluations", evaluations));
            // 单独验证最终回答生成，不依赖上游是否拒绝问题，复现原故障中的情形。
            Map<String, Map<String, Object>> answers = new LinkedHashMap<>();
            ObjectMapper mapper = context.getBean(ObjectMapper.class);
            var answerNode = new FinalAnswerNode(context.getBean(ChatClient.Builder.class),
                    context.getBean(WorkingContext.class), store, mapper);
            for (var task : tasks) {
                String thread = "verify-premise-answer-" + task.taskId() + "-" + UUID.randomUUID();
                String turn = UUID.randomUUID().toString();
                Map<String, Object> input = new LinkedHashMap<>();
                input.put("input", task.question());
                input.put("thread_id", thread);
                input.put("turn_id", turn);
                input.put("current_user_event_id", store.appendUser(thread, turn, task.question()));
                input.put("route", "LOCAL_DATA");
                input.put("research_mode", "DEEP");
                input.put("execution_status", "RUNNING");
                input.put("retrieval_hits", hits);
                // 重放旧的 SUPPORTED 和 SUFFICIENT 标签，复现此前让问题前提直接通过的情况。
                input.put("supported_findings", List.of(task.withEvidenceAssessment("SUPPORTED", "证据满足任务要求")));
                input.put("evidence_status", "SUFFICIENT");
                input.put("evidence_gap", "已有本地资料支持该任务");
                var answer = answerNode.apply(new OverAllState(input));
                answers.put(task.taskId(), answer);
                report(context, "premise-answer-" + task.taskId(), thread,
                        Map.of("input", input, "response", answer));
                assertPaired(events(context, thread));
            }
            assertPaired(events(context, evaluationThread));
            assertEquals("SUPPORTED", evaluations.get("LIMIT").status());
            assertEquals("INSUFFICIENT", evaluations.get("CACHE").status());
            String limitAnswer = answers.get("LIMIT").get("answer").toString();
            assertTrue(limitAnswer.contains("0.42") && limitAnswer.contains("上限"), limitAnswer);
            String cacheAnswer = answers.get("CACHE").get("answer").toString();
            assertTrue(cacheAnswer.contains("未能确认")
                    && (cacheAnswer.contains("缓存") || cacheAnswer.contains("估算")), cacheAnswer);
            for (var answer : answers.values()) {
                assertEquals("SUCCESS", answer.get("execution_status"));
                assertEquals(0, answer.get("answer_invalid_citations"));
                assertEquals(0, answer.get("answer_unsupported_claims"));
                assertEquals(0, answer.get("answer_mismatched_citations"));
                for (JsonNode claim : mapper.valueToTree(answer.get("answer_claims"))) {
                    String text = claim.path("text").asText();
                    if (text.contains("0.42")) {
                        assertTrue(text.contains("上限"), text);
                        assertFalse(text.contains("缓存") || text.contains("估算") || text.contains("实际"), text);
                    }
                }
            }
        }
    }

    @Test
    @Timeout(value = 3, unit = TimeUnit.MINUTES)
    void evaluatesPreviouslyFetchedBodiesBeyondCandidateAndExcerptLimits() throws Exception {
        try (ConfigurableApplicationContext context = start()) {
            ObjectMapper mapper = context.getBean(ObjectMapper.class);
            JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);
            List<ResearchTaskScheduler.ResearchFinding> tasks = new ArrayList<>();
            for (String level : List.of("read_committed", "repeatable_read")) {
                // 重放原始、未经脱敏的工具结果，不重新执行搜索或网页抓取。
                String json = jdbc.queryForObject("""
                        SELECT (r.payload->'result')::text
                        FROM conversation_event r JOIN conversation_event c
                          ON r.call_id = c.call_id AND c.event_type = 'TOOL_CALL'
                        WHERE r.thread_id = ? AND r.event_type = 'TOOL_RESULT'
                          AND c.payload->>'toolName' = 'web_source_check'
                          AND c.payload->'arguments'->>'taskId' = ?
                          AND r.payload->'result'->>'url' LIKE '%/transaction-iso.html'
                        ORDER BY r.id LIMIT 1
                        """, String.class,
                        "verify-evidence-selection-webdeep-20261003-10cb265787", "task_" + level + "_snapshot");
                AiSearchService.WebSource fetched = mapper.readValue(json, AiSearchService.WebSource.class);
                assertTrue(fetched.isVerified());
                assertTrue(fetched.content().length() > 1200 && fetched.content().length() <= 2102);
                List<AiSearchService.WebSource> sources = new ArrayList<>();
                for (int i = 1; i <= 5; i++) {
                    sources.add(new AiSearchService.WebSource("candidate " + i,
                            "https://example.org/candidate/" + i, "candidate only", ""));
                }
                sources.add(fetched);
                String name = level.equals("read_committed") ? "Read Committed" : "Repeatable Read";
                tasks.add(new ResearchTaskScheduler.ResearchFinding(level,
                        "根据 PostgreSQL 官方正文核实 " + name + " 的快照建立时点，以及同一事务内重复 SELECT "
                                + "是否能看到其他事务之后提交的变化。",
                        "WEB", List.of(), "正文明确说明快照建立时点和重复 SELECT 对其他事务后续提交的可见性。",
                        "SUCCEEDED", "PRESENT", "", List.of(), "", sources, "", 0, 1, 1));
            }
            String thread = "verify-web-evidence-replay-" + UUID.randomUUID();
            String turn = UUID.randomUUID().toString();
            context.getBean(ConversationEventStore.class).appendUser(thread, turn,
                    "复用实际抓取的 PostgreSQL 正文验证验收输入裁剪修复");

            var evaluations = context.getBean(ResearchTaskEvidenceEvaluator.class).evaluate(tasks, thread, turn);

            report(context, "web-evidence-replay", thread, Map.of("tasks", tasks, "evaluations", evaluations));
            assertPaired(events(context, thread));
            assertEquals("SUPPORTED", evaluations.get("read_committed").status());
            assertEquals("SUPPORTED", evaluations.get("repeatable_read").status());
            assertTrue(evaluations.values().stream().allMatch(value -> value.sourceUrlsToCheck().isEmpty()));
        }
    }

    private static ResearchTaskScheduler.ResearchFinding premiseFinding(String id, String question,
            String criteria, List<HybridRetrievalService.RetrievalHit> hits) {
        return new ResearchTaskScheduler.ResearchFinding(id, question, "LOCAL_DATA", List.of(), criteria,
                "SUCCEEDED", "PRESENT", "", hits, "", List.of(), "", 1, 0);
    }

    private static ConfigurableApplicationContext start(String... overrides) {
        List<String> arguments = new ArrayList<>(List.of("--spring.main.web-application-type=none",
                "--spring.main.banner-mode=off", "--logging.level.root=WARN"));
        arguments.addAll(List.of(overrides));
        return SpringApplication.run(LiveApplication.class, arguments.toArray(String[]::new));
    }

    // 保留生产组件，但排除 Surefire 类路径中仅供测试使用的 @Configuration 类。
    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration(exclude = {OpenAiAudioSpeechAutoConfiguration.class,
            OpenAiAudioTranscriptionAutoConfiguration.class, OpenAiImageAutoConfiguration.class,
            OpenAiModerationAutoConfiguration.class})
    @ComponentScan(basePackageClasses = DataResearchAgentApplication.class, excludeFilters = {
            @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE, classes = DataResearchAgentApplication.class),
            @ComponentScan.Filter(type = FilterType.REGEX, pattern = ".*Test(?:\\$.*)?")})
    static class LiveApplication {
    }

    private static String chatResponse(ObjectMapper mapper, String text) throws java.io.IOException {
        return mapper.writeValueAsString(Map.of("id", "validation-stub", "object", "chat.completion",
                "created", 0, "model", "validation-stub", "choices", List.of(Map.of("index", 0,
                        "message", Map.of("role", "assistant", "content", text), "finish_reason", "stop"))));
    }

    private static JsonNode finding(JsonNode round, String id) {
        for (JsonNode finding : round.path("research_findings")) {
            if (id.equals(finding.path("taskId").asText())) return finding;
        }
        throw new AssertionError("Missing finding " + id);
    }

    private static List<JsonNode> events(ConfigurableApplicationContext context, String thread) {
        ObjectMapper mapper = context.getBean(ObjectMapper.class);
        return context.getBean(JdbcTemplate.class).query("""
                SELECT id, turn_id, event_type, call_id, payload, created_at::text
                FROM conversation_event WHERE thread_id = ? ORDER BY id
                """, (rs, row) -> {
            var event = mapper.createObjectNode();
            event.put("id", rs.getLong("id"));
            event.put("turn_id", rs.getString("turn_id"));
            event.put("event_type", rs.getString("event_type"));
            event.put("call_id", rs.getString("call_id"));
            event.put("created_at", rs.getString("created_at"));
            try {
                event.set("payload", mapper.readTree(rs.getString("payload")));
            }
            catch (java.io.IOException failure) {
                throw new IllegalStateException(failure);
            }
            return (JsonNode) event;
        }, thread);
    }

    private static void assertPaired(List<JsonNode> events) {
        assertEquals(1, events.stream().map(event -> event.path("turn_id").asText()).distinct().count());
        Map<String, List<String>> pairs = new LinkedHashMap<>();
        for (JsonNode event : events) {
            if (!event.path("call_id").isNull()) {
                pairs.computeIfAbsent(event.path("call_id").asText(), ignored -> new ArrayList<>())
                        .add(event.path("event_type").asText());
            }
        }
        for (List<String> pair : pairs.values()) {
            assertTrue(pair.equals(List.of("LLM_CALL", "LLM_RESULT"))
                    || pair.equals(List.of("TOOL_CALL", "TOOL_RESULT")), pair.toString());
        }
    }

    private static void report(ConfigurableApplicationContext context, String name, String thread,
            Map<String, Object> details) throws java.io.IOException {
        String directory = System.getenv("RESEARCH_LIVE_REPORT_DIR");
        if (directory == null || directory.isBlank()) return;
        Path path = Path.of(directory);
        Files.createDirectories(path);
        Map<String, Object> report = new LinkedHashMap<>(details);
        report.put("thread_id", thread);
        report.put("events", events(context, thread));
        context.getBean(ObjectMapper.class).writerWithDefaultPrettyPrinter()
                .writeValue(path.resolve(name + "-" + thread + ".json").toFile(), report);
        System.out.println("Live verification report: " + path.resolve(name + "-" + thread + ".json"));
    }
}
