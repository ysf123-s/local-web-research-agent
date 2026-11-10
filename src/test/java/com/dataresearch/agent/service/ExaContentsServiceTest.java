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

/** 使用本地模拟服务器，不调用真实 Exa 服务。 */
class ExaContentsServiceTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private HttpServer server;
    private final AtomicReference<String> apiKeyHeader = new AtomicReference<>();
    private final AtomicReference<String> requestBody = new AtomicReference<>();

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void returnsPageTextWithMarkdownRemoved() throws Exception {
        String endpoint = startServer("""
                {"requestId":"r","results":[{"url":"https://example.org/a","title":"A",
                  "text":"# Title\\n\\n- **Spring AI Alibaba Graph** is the [runtime](https://x.y/z).\\n> quoted `code`"}],
                 "statuses":[{"id":"https://example.org/a","status":"success","source":"cached"}]}
                """);

        String text = service(endpoint, "k", 15000).extract("https://example.org/a", 8000);

        assertEquals("Title\n\nSpring AI Alibaba Graph is the runtime.\nquoted code", text);
        assertEquals("k", apiKeyHeader.get());
        JsonNode body = mapper.readTree(requestBody.get());
        assertEquals("https://example.org/a", body.path("urls").path(0).asText());
        assertEquals(20000, body.path("text").path("maxCharacters").asInt());
        assertEquals(7000, body.path("livecrawlTimeout").asInt());
        assertTrue(body.path("maxAgeHours").isMissingNode());
    }

    @Test
    void perUrlErrorStatusBecomesFailureWithTag() throws Exception {
        String endpoint = startServer("""
                {"requestId":"r","results":[],
                 "statuses":[{"id":"https://example.org/a","status":"error",
                   "error":{"tag":"CRAWL_NOT_FOUND","httpStatusCode":404}}]}
                """);

        var exception = assertThrows(IllegalStateException.class,
                () -> service(endpoint, "k", 15000).extract("https://example.org/a", 8000));
        assertTrue(exception.getMessage().contains("CRAWL_NOT_FOUND"), exception.getMessage());
        assertTrue(exception.getMessage().contains("404"), exception.getMessage());
    }

    @Test
    void slowResponseFailsWithinTheCallerLimit() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/contents", exchange -> {
            try {
                Thread.sleep(3000);
            }
            catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
        var service = service("http://127.0.0.1:" + server.getAddress().getPort() + "/contents", "k", 15000);

        long start = System.nanoTime();
        assertThrows(RuntimeException.class, () -> service.extract("https://example.org/a", 600));
        long elapsedMillis = (System.nanoTime() - start) / 1_000_000;

        assertTrue(elapsedMillis < 2500, "elapsed " + elapsedMillis + " ms");
    }

    @Test
    void unavailableWithoutKeyOrWhenDisabled() {
        assertFalse(service("http://127.0.0.1:1/contents", "", 15000).isAvailable());
        ExaContentsProperties disabled = properties("http://127.0.0.1:1/contents", "k");
        disabled.setEnabled(false);
        var disabledService = new ExaContentsService(RestClient.builder(), mapper, disabled);
        assertFalse(disabledService.isAvailable());
        assertThrows(IllegalStateException.class, () -> disabledService.extract("https://example.org/a", 5000));
        assertEquals("exa-contents", disabledService.name());
    }

    private ExaContentsService service(String endpoint, String apiKey, int timeoutMillis) {
        ExaContentsProperties properties = properties(endpoint, apiKey);
        properties.setTimeoutMillis(timeoutMillis);
        return new ExaContentsService(RestClient.builder(), mapper, properties);
    }

    private ExaContentsProperties properties(String endpoint, String apiKey) {
        ExaContentsProperties properties = new ExaContentsProperties();
        properties.setEnabled(true);
        properties.setEndpoint(endpoint);
        properties.setApiKey(apiKey);
        return properties;
    }

    private String startServer(String responseJson) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/contents", exchange -> {
            apiKeyHeader.set(exchange.getRequestHeaders().getFirst("x-api-key"));
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] bytes = responseJson.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/contents";
    }
}
