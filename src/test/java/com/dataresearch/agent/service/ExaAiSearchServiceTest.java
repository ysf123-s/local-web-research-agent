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
class ExaAiSearchServiceTest {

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
    void parsesResultsAsUnverifiedCandidatesUsingHighlightsAsSnippet() throws Exception {
        String endpoint = startServer("""
                {"requestId":"r1","results":[
                  {"id":"x","url":"https://example.org/a","title":"A","publishedDate":"2026-09-30",
                   "author":null,"highlights":["第一段 ","第二段"],"highlightScores":[0.5,0.4]},
                  {"url":"https://example.org/a","title":"A duplicate","highlights":["dup"]},
                  {"url":"","title":"no url"},
                  {"url":"https://example.org/b","title":null,"summary":"摘要 B"}
                ],"costDollars":{"total":0.007}}
                """);

        var result = service(properties(endpoint, "test-key")).search("Spring AI Alibaba 是什么");

        assertEquals("", result.answer());
        assertEquals(2, result.sources().size());
        var first = result.sources().get(0);
        assertEquals("https://example.org/a", first.url());
        assertEquals("A", first.title());
        assertEquals("第一段 … 第二段", first.snippet());
        assertEquals("2026-09-30", first.publishedAt());
        assertEquals("NOT_FETCHED", first.fetchStatus());
        assertFalse(first.isVerified());
        var second = result.sources().get(1);
        assertEquals("", second.title());
        assertEquals("摘要 B", second.snippet());

        assertEquals("test-key", apiKeyHeader.get());
        JsonNode body = mapper.readTree(requestBody.get());
        assertEquals("Spring AI Alibaba 是什么", body.path("query").asText());
        assertEquals("auto", body.path("type").asText());
        assertEquals(5, body.path("numResults").asInt());
        assertEquals(500, body.path("contents").path("highlights").path("maxCharacters").asInt());
        assertTrue(body.path("contents").path("text").isMissingNode());
    }

    @Test
    void failsWhenResponseHasNoSources() throws Exception {
        String endpoint = startServer("""
                {"requestId":"r2","results":[]}
                """);

        var exception = assertThrows(IllegalStateException.class,
                () -> service(properties(endpoint, "k")).search("q"));
        assertTrue(exception.getMessage().contains("没有来源"));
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
        ExaSearchProperties properties = properties(
                "http://127.0.0.1:" + server.getAddress().getPort() + "/search", "k");
        properties.setReadTimeoutMillis(500);
        var service = service(properties);

        long start = System.nanoTime();
        assertThrows(RuntimeException.class, () -> service.search("q"));
        long elapsedMillis = (System.nanoTime() - start) / 1_000_000;

        assertTrue(elapsedMillis < 2500, "elapsed " + elapsedMillis + " ms");
    }

    @Test
    void rejectsMissingKeyBlankQueryAndDisabledSearchBeforeCallingApi() {
        String endpoint = "http://127.0.0.1:1/search";

        assertThrows(IllegalStateException.class,
                () -> service(properties(endpoint, "")).search("q"));
        assertThrows(IllegalArgumentException.class,
                () -> service(properties(endpoint, "k")).search(" "));

        AiSearchProperties disabled = new AiSearchProperties();
        disabled.setEnabled(false);
        var disabledService = new ExaAiSearchService(
                RestClient.builder(), mapper, disabled, properties(endpoint, "k"));
        assertThrows(IllegalStateException.class, () -> disabledService.search("q"));
    }

    private ExaAiSearchService service(ExaSearchProperties properties) {
        AiSearchProperties searchProperties = new AiSearchProperties();
        searchProperties.setEnabled(true);
        searchProperties.setProvider("exa");
        return new ExaAiSearchService(RestClient.builder(), mapper, searchProperties, properties);
    }

    private ExaSearchProperties properties(String endpoint, String apiKey) {
        ExaSearchProperties properties = new ExaSearchProperties();
        properties.setEndpoint(endpoint);
        properties.setApiKey(apiKey);
        return properties;
    }

    private String startServer(String responseJson) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/search", exchange -> {
            apiKeyHeader.set(exchange.getRequestHeaders().getFirst("x-api-key"));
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
