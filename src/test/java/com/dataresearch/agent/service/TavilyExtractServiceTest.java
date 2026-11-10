package com.dataresearch.agent.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 使用本地模拟服务器，不调用真实 Tavily 服务。 */
class TavilyExtractServiceTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private HttpServer server;
    private final AtomicReference<String> authHeader = new AtomicReference<>();
    private final AtomicReference<String> requestBody = new AtomicReference<>();

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void returnsRawContentAndSendsSingleUrlAsText() throws Exception {
        String endpoint = startServer("""
                {"results":[{"url":"https://example.org/a","raw_content":"正文第一段\\n正文第二段"}],
                 "failed_results":[]}
                """);

        String text = service(endpoint, "test-key", true).extract("https://example.org/a");

        assertEquals("正文第一段\n正文第二段", text);
        assertEquals("Bearer test-key", authHeader.get());
        JsonNode body = mapper.readTree(requestBody.get());
        assertEquals("https://example.org/a", body.path("urls").path(0).asText());
        assertEquals(1, body.path("urls").size());
        assertEquals("basic", body.path("extract_depth").asText());
        assertEquals("text", body.path("format").asText());
        // 客户端时限 2000 ms（测试配置）→ 服务端 1.0 秒。
        assertEquals(1.0, body.path("timeout").asDouble());
    }

    @Test
    void serverTimeoutTracksTheRemainingTimeWithinTavilyLimits() throws Exception {
        String endpoint = startServer("""
                {"results":[{"url":"https://example.org/a","raw_content":"text"}],"failed_results":[]}
                """);
        WebExtractProperties properties = new WebExtractProperties();
        properties.setEnabled(true);
        properties.setEndpoint(endpoint);
        properties.setApiKey("k");
        properties.setTimeoutMillis(15000);
        var service = new TavilyExtractService(RestClient.builder(), mapper, properties);

        service.extract("https://example.org/a", 7000);
        assertEquals(6.0, mapper.readTree(requestBody.get()).path("timeout").asDouble());

        assertEquals(1.0, TavilyExtractService.serverTimeoutSeconds(1500));
        assertEquals(14.0, TavilyExtractService.serverTimeoutSeconds(15000));
        assertEquals(60.0, TavilyExtractService.serverTimeoutSeconds(120000));
    }

    @Test
    void surfacesTavilyFailureReason() throws Exception {
        String endpoint = startServer("""
                {"results":[],"failed_results":[{"url":"https://example.org/x","error":"Failed to fetch url"}]}
                """);

        var exception = assertThrows(IllegalStateException.class,
                () -> service(endpoint, "test-key", true).extract("https://example.org/x"));
        assertTrue(exception.getMessage().contains("Failed to fetch url"), exception.getMessage());
    }

    @Test
    void emptyRawContentIsNotTreatedAsText() throws Exception {
        String endpoint = startServer("""
                {"results":[{"url":"https://example.org/a","raw_content":null}],"failed_results":[]}
                """);

        var exception = assertThrows(IllegalStateException.class,
                () -> service(endpoint, "test-key", true).extract("https://example.org/a"));
        assertTrue(exception.getMessage().contains("没有返回正文"), exception.getMessage());
    }

    @Test
    void unavailableWhenDisabledOrKeyMissing() {
        String endpoint = "http://127.0.0.1:1/extract";

        assertFalse(service(endpoint, "k", false).isAvailable());
        assertFalse(service(endpoint, "", true).isAvailable());
        assertTrue(service(endpoint, "k", true).isAvailable());
        assertThrows(IllegalStateException.class,
                () -> service(endpoint, "", true).extract("https://example.org/a"));
        assertThrows(IllegalArgumentException.class,
                () -> service(endpoint, "k", true).extract(" "));
    }

    private TavilyExtractService service(String endpoint, String apiKey, boolean enabled) {
        WebExtractProperties properties = new WebExtractProperties();
        properties.setEnabled(enabled);
        properties.setEndpoint(endpoint);
        properties.setApiKey(apiKey);
        properties.setTimeoutMillis(2000);
        return new TavilyExtractService(RestClient.builder(), mapper, properties);
    }

    private String startServer(String responseJson) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/extract", exchange -> {
            authHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] bytes = responseJson.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/extract";
    }
}
