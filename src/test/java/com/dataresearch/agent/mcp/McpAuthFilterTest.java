package com.dataresearch.agent.mcp;

import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class McpAuthFilterTest {

    private final McpAuthFilter filter = new McpAuthFilter(properties(List.of("http://127.0.0.1:3000"),
            client("alpha", "alpha-key", List.of("get_research_result")),
            client("beta", "beta-key", List.of())));

    @Test
    void identifiesTheClientByItsKeyHash() {
        assertEquals("alpha", filter.authenticate("Bearer alpha-key").id());
        assertEquals("beta", filter.authenticate("bearer beta-key").id());
        assertNull(filter.authenticate("Bearer wrong-key"));
        assertNull(filter.authenticate("alpha-key"));
        assertNull(filter.authenticate("Bearer "));
        assertNull(filter.authenticate(null));
        assertNull(filter.authenticate("Bearer " + "k".repeat(600)));
    }

    @Test
    void rejectsMissingKeysWithBearerChallenge() throws Exception {
        var exchange = exchange(null, null);

        filter.doFilter(exchange.request, exchange.response, exchange.chain);

        verify(exchange.response).setStatus(401);
        verify(exchange.response).setHeader("WWW-Authenticate", "Bearer");
        verify(exchange.chain, never()).doFilter(any(), any());
    }

    @Test
    void rejectsForeignOriginsEvenWithAValidKey() throws Exception {
        var exchange = exchange("Bearer alpha-key", "http://evil.example");

        filter.doFilter(exchange.request, exchange.response, exchange.chain);

        verify(exchange.response).setStatus(403);
        verify(exchange.chain, never()).doFilter(any(), any());
        assertTrue(exchange.body.toString().contains("Origin"));
    }

    @Test
    void passesAuthenticatedRequestsWithTheCallerAttached() throws Exception {
        for (String origin : new String[] {null, "http://127.0.0.1:3000"}) {
            var exchange = exchange("Bearer alpha-key", origin);

            filter.doFilter(exchange.request, exchange.response, exchange.chain);

            verify(exchange.request).setAttribute(eq(McpCaller.ATTRIBUTE), any(McpCaller.class));
            verify(exchange.chain).doFilter(exchange.request, exchange.response);
        }
    }

    @Test
    void rejectsBadClientConfiguration() {
        assertThrows(IllegalStateException.class, () -> new McpAuthFilter(properties(List.of(),
                client("bad id", "k", List.of()))));
        McpProperties.Client noHash = client("alpha", "k", List.of());
        noHash.setKeySha256("abc");
        assertThrows(IllegalStateException.class, () -> new McpAuthFilter(properties(List.of(), noHash)));
        assertThrows(IllegalStateException.class, () -> new McpAuthFilter(properties(List.of(),
                client("alpha", "a", List.of()), client("alpha", "b", List.of()))));
    }

    @Test
    void auditSummaryKeepsShortValuesAndOnlyTheLengthOfContent() {
        Map<String, Object> summary = McpAuditLog.summarize(Map.of("content", "secret document",
                "question", "q".repeat(300), "top_k", 3));

        assertEquals("15 chars", summary.get("content"));
        assertEquals(McpAuditLog.MAX_VALUE + 1, ((String) summary.get("question")).length());
        assertEquals(3, summary.get("top_k"));
    }

    static McpProperties.Client client(String id, String key, List<String> tools) {
        McpProperties.Client client = new McpProperties.Client();
        client.setId(id);
        client.setKeySha256(HexFormat.of().formatHex(McpAuthFilter.sha256(key)));
        client.setTools(tools);
        return client;
    }

    static McpProperties properties(List<String> origins, McpProperties.Client... clients) {
        McpProperties properties = new McpProperties();
        properties.setClients(List.of(clients));
        properties.setAllowedOrigins(origins);
        return properties;
    }

    private record Exchange(HttpServletRequest request, HttpServletResponse response, FilterChain chain,
                            StringWriter body) { }

    private static Exchange exchange(String authorization, String origin) throws Exception {
        HttpServletRequest request = mock(HttpServletRequest.class);
        HttpServletResponse response = mock(HttpServletResponse.class);
        FilterChain chain = mock(FilterChain.class);
        StringWriter body = new StringWriter();
        when(request.getHeader("Authorization")).thenReturn(authorization);
        when(request.getHeader("Origin")).thenReturn(origin);
        when(request.getRequestURI()).thenReturn("/mcp");
        when(request.getDispatcherType()).thenReturn(jakarta.servlet.DispatcherType.REQUEST);
        when(response.getWriter()).thenReturn(new PrintWriter(body));
        return new Exchange(request, response, chain, body);
    }
}