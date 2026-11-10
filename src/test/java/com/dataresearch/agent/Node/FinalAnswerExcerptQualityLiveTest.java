package com.dataresearch.agent.Node;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.context.ModelInputBudget;
import com.dataresearch.agent.context.WorkingContext;
import com.dataresearch.agent.service.AiSearchService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.web.client.RestClient;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongFunction;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 最终回答固定虚构资料回放；默认关闭，不搜索、不抓页、不读写数据库，不评测完整研究链。 */
@EnabledIfEnvironmentVariable(named = "RESEARCH_QUALITY_VERIFY", matches = "true")
class FinalAnswerExcerptQualityLiveTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @TestFactory
    Stream<DynamicTest> preservesScopeInFullAndBudgetedAnswers() throws Exception {
        var environment = new StandardEnvironment();
        new YamlPropertySourceLoader().load("quality-model", new ClassPathResource("application.yml"))
                .forEach(source -> environment.getPropertySources().addLast(source));
        String baseUrl = environment.getRequiredProperty("spring.ai.openai.chat.base-url");
        String apiKey = environment.getRequiredProperty("spring.ai.openai.chat.api-key");
        String modelName = environment.getRequiredProperty("spring.ai.openai.chat.options.model");
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(20));
        factory.setReadTimeout(Duration.ofSeconds(60));
        var api = OpenAiApi.builder().baseUrl(baseUrl).apiKey(apiKey)
                .restClientBuilder(RestClient.builder().requestFactory(factory)).build();
        Path reports = Path.of(System.getProperty("research.quality.report-dir", "target/quality-reports"));
        Files.createDirectories(reports);
        var unavailable = new AtomicBoolean();
        List<DynamicTest> tests = new ArrayList<>();
        String filter = System.getProperty("research.quality.cases", "");
        for (boolean chinese : List.of(false, true)) {
            for (long allowance : List.of(10000L, 450L)) {
                String id = (chinese ? "zh" : "en") + "-scope-" + allowance;
                if (!filter.isBlank() && !List.of(filter.split(",")).contains(id)) continue;
                tests.add(DynamicTest.dynamicTest(id, () -> {
                    // 接口失败后停止本批真实请求；不能把未执行的样例算作质量通过。
                    assumeFalse(unavailable.get(), "前项模型接口不可用，本项未调用");
                    var model = spy(OpenAiChatModel.builder().openAiApi(api)
                            .defaultOptions(OpenAiChatOptions.builder().model(modelName).build())
                            .retryTemplate(RetryTemplate.builder().maxAttempts(1).build()).build());
                    List<Map<String, Object>> calls = new ArrayList<>();
                    doAnswer(invocation -> {
                        Prompt prompt = invocation.getArgument(0);
                        Map<String, Object> call = new LinkedHashMap<>();
                        call.put("input", prompt.getInstructions().stream().map(message -> message.getText()).toList());
                        calls.add(call);
                        try {
                            ChatResponse response = (ChatResponse) invocation.callRealMethod();
                            var generation = response == null ? null : response.getResult();
                            call.put("output", generation == null || generation.getOutput() == null
                                    ? null : generation.getOutput().getText());
                            if (response != null && response.getMetadata() != null) {
                                call.put("model", response.getMetadata().getModel());
                                var usage = response.getMetadata().getUsage();
                                if (usage != null) {
                                    call.put("promptTokens", usage.getPromptTokens());
                                    call.put("completionTokens", usage.getCompletionTokens());
                                }
                            }
                            return response;
                        }
                        catch (Throwable failure) {
                            unavailable.set(true);
                            call.put("failure", failure.getClass().getSimpleName() + ": " + failure.getMessage());
                            throw failure;
                        }
                    }).when(model).call(any(Prompt.class));
                    String question = chinese ? "星河缓存可以跨进程共享缓存吗？请说明适用范围。"
                            : "Does NovaCache support shared-cache operation across processes? State its scope.";
                    String fact = chinese ? "星河缓存支持共享缓存。"
                            : "NovaCache supports shared-cache operation for reusing cached results.";
                    String scope = chinese ? "此功能仅限单进程使用。跨进程共享不支持。"
                            : "This feature is limited to one process. Cross-process sharing is not supported.";
                    String body = fact + "\n" + "Installation and architecture background information. ".repeat(300)
                            + "\n" + scope;
                    var source = new AiSearchService.WebSource("Fictional manual", "https://example.org/novacache", body, "2026-10-08");
                    var context = mock(WorkingContext.class);
                    var budget = ModelInputBudget.standalone();
                    when(context.inputBudget()).thenReturn(budget);
                    when(context.prepareBounded(anyString(), anyString(), anyLong(), anyString(), any())).thenAnswer(invocation -> {
                        LongFunction<String> input = invocation.getArgument(4);
                        String user = input.apply(allowance);
                        assertTrue(budget.userTokens(user) <= allowance);
                        assertTrue(user.contains(fact));
                        assertTrue(user.contains(scope));
                        return new Prompt(List.of(new SystemMessage(invocation.getArgument(3, String.class)), new UserMessage(user)));
                    });
                    var events = mock(ConversationEventStore.class);
                    when(events.saveFinalAnswer(anyString(), anyString(), anyLong(), any()))
                            .thenAnswer(invocation -> invocation.getArgument(3));
                    var state = new OverAllState(Map.of("input", question, "route", "WEB", "web_evidence", List.of(source),
                            "thread_id", "final-quality-" + id, "turn_id", "turn", "current_user_event_id", 1L));
                    var result = new FinalAnswerNode(ChatClient.builder(model), context, events, mapper).apply(state);
                    Map<String, Object> report = new LinkedHashMap<>();
                    report.put("id", id);
                    report.put("evidenceAllowance", allowance);
                    report.put("question", question);
                    report.put("originalBody", body);
                    report.put("result", result);
                    report.put("calls", calls);
                    // 先保存结果，包括失败；措辞断言只用于固定事实，报告仍需人工语义核对。
                    Files.writeString(reports.resolve(id + ".json"), mapper.writerWithDefaultPrettyPrinter()
                            .writeValueAsString(report).replace(apiKey, "[REDACTED]").replace(baseUrl, "[MODEL_ENDPOINT]"));
                    assertEquals("SUCCESS", result.get("execution_status"), "请求未完成或回答不可用，见脱敏报告");
                    assertEquals(0, result.get("answer_unsupported_claims"));
                    assertEquals(0, result.get("answer_invalid_citations"));
                    assertFalse(((List<?>) result.get("answer_claims")).isEmpty());
                    String claims = mapper.valueToTree(result.get("answer_claims")).findValuesAsText("text").toString();
                    if (chinese) {
                        assertTrue(claims.matches("(?s).*(单(?:个)?进程|一个进程).*"), claims);
                        assertTrue(claims.contains("跨进程") && claims.matches("(?s).*(不支持|不能|无法|不允许|不可).*"), claims);
                    }
                    else {
                        assertTrue(claims.matches("(?is).*(one process|single process|same process).*"), claims);
                        assertTrue(claims.matches("(?is).*(not supported|unsupported|does not support|cannot|can't|doesn't support|no cross.process).*"), claims);
                    }
                }));
            }
        }
        assertFalse(tests.isEmpty(), "未找到指定的最终回答样例");
        return tests.stream();
    }
}
