package com.dataresearch.agent.Node;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.service.AiSearchService;
import com.dataresearch.agent.service.HybridRetrievalService;
import com.dataresearch.agent.service.WebSourceCheckService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.ai.chat.client.ChatClient;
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
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;

/** 固定虚构资料回放；显式启用后只调用真实聊天模型，不执行搜索、抓页或数据库读写。 */
@EnabledIfEnvironmentVariable(named = "RESEARCH_QUALITY_VERIFY", matches = "true")
class EvidenceGateQualityLiveTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @TestFactory
    Stream<DynamicTest> fixedEvidenceDecisions() throws Exception {
        JsonNode cases = mapper.readTree(new ClassPathResource("quality/evidence-gate-cases.json").getInputStream());
        var environment = new StandardEnvironment();
        var sources = new YamlPropertySourceLoader().load("quality-model", new ClassPathResource("application.yml"));
        sources.forEach(source -> environment.getPropertySources().addLast(source));
        String baseUrl = environment.getRequiredProperty("spring.ai.openai.chat.base-url");
        String apiKey = environment.getRequiredProperty("spring.ai.openai.chat.api-key");
        String modelName = environment.getRequiredProperty("spring.ai.openai.chat.options.model");
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(20));
        factory.setReadTimeout(Duration.ofSeconds(90));
        // 与已有请求结构测试使用同一 Spring AI 1.1.2 构建方式，避免启动整个应用和数据库。
        var api = OpenAiApi.builder().baseUrl(baseUrl).apiKey(apiKey)
                .restClientBuilder(RestClient.builder().requestFactory(factory)).build();
        var options = OpenAiChatOptions.builder().model(modelName).build();
        Path reportDir = Path.of(System.getProperty("research.quality.report-dir", "target/quality-reports"));
        Files.createDirectories(reportDir);
        List<DynamicTest> tests = new ArrayList<>();
        String filter = System.getProperty("research.quality.cases", "");
        for (JsonNode fixture : cases) {
            if (!filter.isBlank() && !List.of(filter.split(",")).contains(fixture.path("id").asText())) continue;
            tests.add(DynamicTest.dynamicTest(fixture.path("id").asText(), () -> {
                List<Map<String, Object>> calls = new ArrayList<>();
                var model = spy(OpenAiChatModel.builder().openAiApi(api).defaultOptions(options)
                        .retryTemplate(RetryTemplate.builder().maxAttempts(1).build()).build());
                doAnswer(invocation -> {
                    Prompt prompt = invocation.getArgument(0);
                    Map<String, Object> call = new LinkedHashMap<>();
                    call.put("input", prompt.getInstructions().stream().map(message -> message.getText()).toList());
                    calls.add(call);
                    ChatResponse response;
                    try {
                        response = (ChatResponse) invocation.callRealMethod();
                    }
                    catch (Throwable failure) {
                        call.put("failure", failure.getClass().getSimpleName() + ": " + failure.getMessage());
                        throw failure;
                    }
                    var generation = response == null ? null : response.getResult();
                    call.put("output", generation == null || generation.getOutput() == null
                            ? null : generation.getOutput().getText());
                    var metadata = response == null ? null : response.getMetadata();
                    if (metadata != null) {
                        call.put("model", metadata.getModel());
                        var usage = metadata.getUsage();
                        if (usage != null) {
                            call.put("promptTokens", usage.getPromptTokens());
                            call.put("completionTokens", usage.getCompletionTokens());
                        }
                    }
                    if (generation != null && generation.getMetadata() != null)
                        call.put("finishReason", generation.getMetadata().getFinishReason());
                    return response;
                }).when(model).call(any(Prompt.class));
                Map<String, Object> state = state(fixture);
                var gate = new EvidenceGateNode(ChatClient.builder(model), mapper, 2,
                        mock(WebSourceCheckService.class), mock(ConversationEventStore.class));
                Map<String, Object> result = gate.apply(new OverAllState(state));
                String expected = fixture.path("expectedStatus").asText();
                Map<String, Object> report = new LinkedHashMap<>();
                report.put("id", fixture.path("id").asText());
                report.put("expectedStatus", expected);
                report.put("passed", expected.equals(result.get("evidence_status")));
                report.put("state", state);
                report.put("result", result);
                report.put("calls", calls);
                // 输出仅包含固定资料和模型结果；不存请求头、URL 配置或 API 凭据。
                String json = mapper.writerWithDefaultPrettyPrinter().writeValueAsString(report)
                        .replace(apiKey, "[REDACTED]").replace(baseUrl, "[MODEL_ENDPOINT]");
                Files.writeString(reportDir.resolve(fixture.path("id").asText() + ".json"), json);
                assertNotEquals("UNAVAILABLE", result.get("evidence_status"), "模型调用未完成，请查看脱敏报告");
                assertEquals(expected, result.get("evidence_status"), fixture.path("id").asText());
            }));
        }
        assertFalse(tests.isEmpty(), "未找到指定的质量样例");
        return tests.stream();
    }

    private Map<String, Object> state(JsonNode fixture) {
        String id = fixture.path("id").asText();
        String question = fixture.path("question").asText();
        Map<String, Object> state = new HashMap<>();
        state.put("thread_id", "quality-fixture-" + id);
        state.put("turn_id", "quality-turn");
        state.put("input", question);
        state.put("route", fixture.path("route").asText());
        state.put("research_mode", "SIMPLE");
        state.put("web_attempts", 2); // 固定回放不补搜；验收只判断当前提供的材料。
        state.put("search_query", question);
        state.put("web_query", question);
        state.put("web_status", "OK");
        state.put("web_answer", fixture.path("generatedAnswer").asText());
        state.put("retrieval_hits", fixture.has("localText") ? List.of(new HybridRetrievalService.RetrievalHit(
                "L-quality", fixture.path("localText").asText(), "P-quality", "固定虚构运行记录", "",
                Map.of("source", "quality-fixture"), 1.0, List.of("KEYWORD"))) : List.of());
        List<AiSearchService.WebSource> web = new ArrayList<>();
        for (JsonNode source : fixture.path("web")) {
            String content = source.path("content").asText();
            web.add(content.isBlank()
                    ? new AiSearchService.WebSource(source.path("title").asText(), source.path("url").asText(),
                            "", source.path("publishedAt").asText())
                    : AiSearchService.WebSource.verified(source.path("title").asText(), source.path("url").asText(),
                            "", source.path("publishedAt").asText(), content, "fixed-fixture"));
        }
        state.put("web_evidence", web);
        return state;
    }
}
