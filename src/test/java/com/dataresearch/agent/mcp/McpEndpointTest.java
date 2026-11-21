package com.dataresearch.agent.mcp;

import com.dataresearch.agent.mapper.McpAuditMapper;
import com.dataresearch.agent.service.HybridRetrievalService;
import com.dataresearch.agent.service.ResearchService;
import com.dataresearch.agent.service.VectorDocumentService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.mcp.server.autoconfigure.McpServerStatelessWebMvcAutoConfiguration;
import org.springframework.ai.mcp.server.common.autoconfigure.McpServerObjectMapperAutoConfiguration;
import org.springframework.ai.mcp.server.common.autoconfigure.McpServerStatelessAutoConfiguration;
import org.springframework.ai.mcp.server.common.autoconfigure.StatelessToolCallbackConverterAutoConfiguration;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.http.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.DispatcherServletAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.ServletWebServerFactoryAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 启动只含 MCP 组件的嵌入式 Web 服务，用真实 HTTP + JSON-RPC 验证认证、Origin、工具列表、授权与会话隔离。 */
class McpEndpointTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ResearchService RESEARCH = mock(ResearchService.class);
    private static final McpAuditMapper AUDIT = mock(McpAuditMapper.class);
    private static final HttpClient HTTP = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build();
    private static ConfigurableApplicationContext context;
    private static URI endpoint;

    @SpringBootConfiguration
    @EnableConfigurationProperties
    @ImportAutoConfiguration({ServletWebServerFactoryAutoConfiguration.class, DispatcherServletAutoConfiguration.class,
            WebMvcAutoConfiguration.class, HttpMessageConvertersAutoConfiguration.class, JacksonAutoConfiguration.class,
            McpServerObjectMapperAutoConfiguration.class, McpServerStatelessAutoConfiguration.class,
            McpServerStatelessWebMvcAutoConfiguration.class, StatelessToolCallbackConverterAutoConfiguration.class})
    @Import({McpServerConfig.class, McpProperties.class, ResearchMcpTools.class, McpAuditLog.class})
    static class App {
        @Bean ResearchService researchService() { return RESEARCH; }
        @Bean HybridRetrievalService hybridRetrievalService() { return mock(HybridRetrievalService.class); }
        @Bean VectorDocumentService vectorDocumentService() { return mock(VectorDocumentService.class); }
        @Bean McpAuditMapper mcpAuditMapper() { return AUDIT; }
    }

    @BeforeAll
    static void startServer() {
        context = new SpringApplicationBuilder(App.class).web(WebApplicationType.SERVLET).properties(
                "server.port=0", "server.address=127.0.0.1",
                "spring.ai.mcp.server.protocol=STATELESS",
                "spring.ai.mcp.server.annotation-scanner.enabled=false",
                "research.mcp.allowed-origins=http://127.0.0.1:3000",
                "research.mcp.clients[0].id=alpha",
                "research.mcp.clients[0].key-sha256=" + hash("alpha-key"),
                "research.mcp.clients[0].tools=start_research,get_research_result",
                "research.mcp.clients[1].id=beta",
                "research.mcp.clients[1].key-sha256=" + hash("beta-key"),
                "research.mcp.clients[1].tools=get_research_result").run();
        int port = ((ServletWebServerApplicationContext) context).getWebServer().getPort();
        endpoint = URI.create("http://127.0.0.1:" + port + "/mcp");
    }

    @AfterAll
    static void stopServer() {
        if (context != null) context.close();
    }

    @BeforeEach
    void resetMocks() {
        reset(RESEARCH, AUDIT);
    }

    @Test
    void listsExactlyTheFourResearchTools() throws Exception {
        HttpResponse<String> response = post("alpha-key", null, rpc(1, "tools/list", Map.of()));

        assertEquals(200, response.statusCode(), response.body());
        Set<String> names = new HashSet<>();
        JSON.readTree(response.body()).path("result").path("tools").forEach(tool -> names.add(tool.path("name").asText()));
        assertEquals(ResearchMcpTools.NAMES, names);
    }

    @Test
    void rejectsMissingOrWrongKeysAndForeignOrigins() throws Exception {
        String body = rpc(1, "tools/list", Map.of());

        assertEquals(401, post(null, null, body).statusCode());
        assertEquals(401, post("guess", null, body).statusCode());
        assertEquals(403, post("alpha-key", "http://evil.example", body).statusCode());
        assertEquals(200, post("alpha-key", "http://127.0.0.1:3000", body).statusCode());
    }

    @Test
    void toolCallsRunAsTheAuthenticatedClientInItsOwnNamespace() throws Exception {
        when(RESEARCH.status("mcp:alpha:default", "t1")).thenReturn(Map.of("resume_status", "RUNNING",
                "next_node", "research_plan", "tool_call_count", 0));

        HttpResponse<String> response = post("alpha-key", null, rpc(2, "tools/call",
                Map.of("name", "get_research_result", "arguments", Map.of("turn_id", "t1"))));

        assertEquals(200, response.statusCode(), response.body());
        JsonNode result = JSON.readTree(response.body()).path("result");
        assertEquals(false, result.path("isError").asBoolean());
        JsonNode payload = JSON.readTree(result.path("content").get(0).path("text").asText());
        assertEquals("RUNNING", payload.path("status").asText());
        assertEquals("research_plan", payload.path("stage").asText());
        verify(AUDIT, timeout(2000)).insert(eq("alpha"), eq("get_research_result"), anyString(), eq("OK"), anyLong(), isNull());
    }

    @Test
    void clientsCannotCallToolsOutsideTheirGrant() throws Exception {
        HttpResponse<String> response = post("beta-key", null, rpc(3, "tools/call",
                Map.of("name", "start_research", "arguments", Map.of("question", "q"))));

        assertEquals(200, response.statusCode(), response.body());
        JsonNode result = JSON.readTree(response.body()).path("result");
        assertTrue(result.path("isError").asBoolean());
        verify(RESEARCH, never()).start(anyString(), anyString());
        verify(AUDIT, timeout(2000)).insert(eq("beta"), eq("start_research"), anyString(), eq("DENIED"), anyLong(), isNull());
    }

    private static HttpResponse<String> post(String key, String origin, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(endpoint)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (key != null) request.header("Authorization", "Bearer " + key);
        if (origin != null) request.header("Origin", origin);
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String rpc(int id, String method, Map<String, Object> params) throws Exception {
        return JSON.writeValueAsString(Map.of("jsonrpc", "2.0", "id", id, "method", method, "params", params));
    }

    private static String hash(String key) {
        return HexFormat.of().formatHex(McpAuthFilter.sha256(key));
    }
}