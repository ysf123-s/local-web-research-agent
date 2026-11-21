package com.dataresearch.agent.evaluation;

import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.service.ResearchService;
import com.dataresearch.agent.service.VectorDocumentService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.boot.Banner;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.dataresearch.agent.support.ChatResponses.of;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 启动只含评测组件的 Spring 上下文：研究服务、事件存储、向量库和模型都是桩，验证开关、装配和配置快照。 */
class EvaluationRunnerTest {

    @TempDir
    Path dir;

    private final ResearchService research = mock(ResearchService.class);
    private final ConversationEventStore events = mock(ConversationEventStore.class);
    private final VectorDocumentService documents = mock(VectorDocumentService.class);
    private final ChatClient.Builder builder = mock(ChatClient.Builder.class);

    @SpringBootConfiguration
    @EnableConfigurationProperties
    @Import({EvaluationProperties.class, EvaluationRunner.class})
    static class App {
    }

    @Test
    void isOffUnlessExplicitlyEnabled() {
        try (var context = start()) {
            assertTrue(context.getBeansOfType(EvaluationRunner.class).isEmpty());
        }
    }

    @Test
    void runsTheFrozenSetThroughResearchServiceWithoutRecordingEndpointsOrKeys() throws Exception {
        ChatClient client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        when(builder.build()).thenReturn(client);
        when(client.prompt().user(anyString()).call().chatResponse()).thenReturn(of("""
                {"facts":[{"id":"F1","verdict":"COVERED","reason":""},{"id":"F2","verdict":"COVERED","reason":""}],
                 "claims":[],"forbidden":[],"abstained":false,"summary":""}
                """));
        when(research.ask(anyString(), startsWith("eval-agent-low-"))).thenReturn(Map.of("route", "DIRECT",
                "research_mode", "SIMPLE", "execution_status", "SUCCESS", "answer", "RRF 按 1/(k+rank) 求和",
                "turn_id", "t-1"));
        when(events.latestUser(anyString(), eq(""))).thenReturn(Optional.empty());
        when(events.turnEvents(anyString(), eq("t-1"), anyLong(), anyInt())).thenReturn(List.of());
        when(documents.index(anyString(), anyString(), anyString())).thenReturn(1);

        // 应用启动完成时 Spring 调用 ApplicationRunner；exit-on-finish=false 让测试进程不退出。
        try (var ignored = start("--research.evaluation.enabled=true", "--research.evaluation.exit-on-finish=false",
                "--research.evaluation.output-dir=" + dir, "--research.evaluation.cases=direct-rrf",
                "--research.evaluation.judge-reasoning-effort=", "--research.execution.task-mode=agent",
                "--spring.ai.openai.chat.options.reasoning-effort=low", "--spring.ai.openai.chat.options.model=test-model",
                "--spring.ai.openai.chat.api-key=sk-secret-value",
                "--spring.ai.openai.chat.base-url=https://private-endpoint.example",
                "--spring.datasource.url=jdbc:postgresql://127.0.0.1:5432/research_agent_eval?sslmode=disable")) {
            String run = Files.readString(dir.resolve(EvalReports.RUN_FILE), StandardCharsets.UTF_8);
            assertFalse(run.contains("sk-secret-value"));
            assertFalse(run.contains("private-endpoint"));
            assertFalse(run.contains("127.0.0.1"));
            RunRecord.RunInfo info = EvalReports.readRunInfo(dir, new ObjectMapper()).orElseThrow();
            assertEquals("agent-low", info.variant());
            assertEquals("research_agent_eval", info.settings().get("database"));
            assertEquals("agent", info.settings().get("research.execution.task-mode"));
            List<RunRecord> records = EvalReports.readResults(dir, new ObjectMapper());
            assertEquals(1, records.size());
            assertTrue(records.get(0).score().pass(), records.get(0).score().failures().toString());
            verify(documents, times(3)).index(startsWith("eval-"), eq("LOCAL"), anyString());
        }
    }

    @Test
    void rejectsUnknownCommands() {
        try (var context = start("--research.evaluation.enabled=true", "--research.evaluation.exit-on-finish=false",
                "--research.evaluation.command=delete", "--research.evaluation.output-dir=" + dir)) {
            assertThrows(IllegalArgumentException.class, () -> context.getBean(EvaluationRunner.class).execute());
        }
    }

    private ConfigurableApplicationContext start(String... args) {
        return new SpringApplicationBuilder(App.class).web(WebApplicationType.NONE).bannerMode(Banner.Mode.OFF)
                .initializers(context -> {
                    var beans = context.getBeanFactory();
                    beans.registerSingleton("researchService", research);
                    beans.registerSingleton("conversationEventStore", events);
                    beans.registerSingleton("vectorDocumentService", documents);
                    beans.registerSingleton("chatClientBuilder", builder);
                    beans.registerSingleton("objectMapper", new ObjectMapper());
                })
                .run(args);
    }
}
