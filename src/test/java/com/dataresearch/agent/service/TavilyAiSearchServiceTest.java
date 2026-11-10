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
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 使用本地模拟服务器，不调用真实 Tavily 服务。 */
class TavilyAiSearchServiceTest {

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
    void parsesResultsAsUnverifiedCandidatesAndTreatsNullAnswerAsEmpty() throws Exception {
        String endpoint = startServer("""
                {"query":"q","answer":null,"results":[
                  {"url":"https://example.org/a","title":"A","content":"摘要 A","score":0.9},
                  {"url":"https://example.org/a","title":"A duplicate","content":"dup"},
                  {"url":"","title":"no url","content":"skip"},
                  {"url":"https://example.org/b","title":"B","content":"摘要 B",
                   "published_date":"2026-09-30"}
                ]}
                """);

        var result = service(endpoint, "test-key").search("Spring AI Alibaba 是什么");

        assertEquals("", result.answer());
        assertEquals(2, result.sources().size());
        var first = result.sources().get(0);
        assertEquals("https://example.org/a", first.url());
        assertEquals("A", first.title());
        assertEquals("摘要 A", first.snippet());
        assertEquals("", first.publishedAt());
        assertEquals("NOT_FETCHED", first.fetchStatus());
        assertFalse(first.isVerified());
        assertEquals("2026-09-30", result.sources().get(1).publishedAt());

        assertEquals("Bearer test-key", authHeader.get());
        JsonNode body = mapper.readTree(requestBody.get());
        assertEquals("Spring AI Alibaba 是什么", body.path("query").asText());
        assertEquals(3, body.path("max_results").asInt());
        assertFalse(body.path("include_answer").asBoolean(true));
    }

    @Test
    void keepsAnswerWhenTavilyReturnsOne() throws Exception {
        String endpoint = startServer("""
                {"answer":"summary","results":[]}
                """);

        var result = service(endpoint, "test-key").search("q");

        assertEquals("summary", result.answer());
        assertTrue(result.sources().isEmpty());
    }

    @Test
    void failsWhenResponseHasNeitherAnswerNorSources() throws Exception {
        String endpoint = startServer("""
                {"answer":null,"results":[]}
                """);

        var exception = assertThrows(IllegalStateException.class,
                () -> service(endpoint, "test-key").search("q"));
        assertTrue(exception.getMessage().contains("没有答案或来源"));
    }

    @Test
    void slowResponseFailsAfterReadTimeoutInsteadOfWaitingForever() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/search", exchange -> {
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
        AiSearchProperties properties = properties(
                "http://127.0.0.1:" + server.getAddress().getPort() + "/search", "k");
        properties.setReadTimeoutMillis(500);
        var service = new TavilyAiSearchService(RestClient.builder(), mapper, properties);

        long start = System.nanoTime();
        assertThrows(RuntimeException.class, () -> service.search("q"));
        long elapsedMillis = (System.nanoTime() - start) / 1_000_000;

        assertTrue(elapsedMillis < 2500, "elapsed " + elapsedMillis + " ms");
    }

    @Test
    void rejectsMissingKeyBlankQueryAndDisabledSearchBeforeCallingApi() {
        String endpoint = "http://127.0.0.1:1/search";

        assertThrows(IllegalStateException.class, () -> service(endpoint, "").search("q"));
        assertThrows(IllegalArgumentException.class, () -> service(endpoint, "k").search(" "));

        AiSearchProperties disabled = properties(endpoint, "k");
        disabled.setEnabled(false);
        var disabledService = new TavilyAiSearchService(RestClient.builder(), mapper, disabled);
        assertThrows(IllegalStateException.class, () -> disabledService.search("q"));
    }

    private TavilyAiSearchService service(String endpoint, String apiKey) {
        return new TavilyAiSearchService(RestClient.builder(), mapper, properties(endpoint, apiKey));
    }

    private AiSearchProperties properties(String endpoint, String apiKey) {
        AiSearchProperties properties = new AiSearchProperties();
        properties.setEnabled(true);
        properties.setProvider("tavily");
        properties.setEndpoint(endpoint);
        properties.setApiKey(apiKey);
        properties.setExtraBody(Map.of("max_results", 3, "include_answer", false));
        return properties;
    }

    private String startServer(String responseJson) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/search", exchange -> {
            authHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] bytes = responseJson.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/search";
    }
}
