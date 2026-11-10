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

/** 使用本地模拟服务器，不调用真实 AI 搜索端点。 */
class OpenAiCompatibleAiSearchServiceTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private HttpServer server;
    private final AtomicReference<String> requestBody = new AtomicReference<>();

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void sendsChatRequestAndCollectsSourcesAsUnverifiedCandidates() throws Exception {
        String endpoint = startServer("""
                {"choices":[{"message":{"content":"答案"}}],
                 "search_info":{"search_results":[
                   {"url":"https://example.org/a","title":"A","snippet":"摘要 A"}]},
                 "citations":["https://example.org/a","https://example.org/b"]}
                """);

        var result = service(properties(endpoint)).search("问题");

        assertEquals("答案", result.answer());
        assertEquals(2, result.sources().size());
        assertEquals("摘要 A", result.sources().get(0).snippet());
        assertEquals("https://example.org/b", result.sources().get(1).url());
        assertFalse(result.sources().get(0).isVerified());

        JsonNode body = mapper.readTree(requestBody.get());
        assertEquals("search-model", body.path("model").asText());
        assertEquals("问题", body.path("messages").path(0).path("content").asText());
        assertTrue(body.path("enable_search").asBoolean());
    }

    @Test
    void slowResponseFailsAfterChatReadTimeoutInsteadOfWaitingForever() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/chat", exchange -> {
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
                "http://127.0.0.1:" + server.getAddress().getPort() + "/chat");
        properties.setChatReadTimeoutMillis(500);
        var service = service(properties);

        long start = System.nanoTime();
        assertThrows(RuntimeException.class, () -> service.search("q"));
        long elapsedMillis = (System.nanoTime() - start) / 1_000_000;

        assertTrue(elapsedMillis < 2500, "elapsed " + elapsedMillis + " ms");
    }

    @Test
    void rejectsMissingModelBeforeCallingApi() {
        AiSearchProperties properties = properties("http://127.0.0.1:1/chat");
        properties.setModel("");

        var exception = assertThrows(IllegalStateException.class,
                () -> service(properties).search("q"));
        assertTrue(exception.getMessage().contains("model"));
    }

    private OpenAiCompatibleAiSearchService service(AiSearchProperties properties) {
        return new OpenAiCompatibleAiSearchService(RestClient.builder(), mapper, properties);
    }

    private AiSearchProperties properties(String endpoint) {
        AiSearchProperties properties = new AiSearchProperties();
        properties.setEnabled(true);
        properties.setProvider("openai-compatible");
        properties.setEndpoint(endpoint);
        properties.setApiKey("k");
        properties.setModel("search-model");
        properties.setExtraBody(Map.of("enable_search", true));
        return properties;
    }

    private String startServer(String responseJson) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/chat", exchange -> {
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] bytes = responseJson.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/chat";
    }
}
