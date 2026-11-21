package com.dataresearch.agent.mcp;

import com.dataresearch.agent.service.HybridRetrievalService;
import com.dataresearch.agent.service.ResearchService;
import com.dataresearch.agent.service.VectorDocumentService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ResearchMcpToolsTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final McpCaller ALPHA = new McpCaller("alpha", ResearchMcpTools.NAMES);
    private static final McpCaller READER = new McpCaller("reader", Set.of(ResearchMcpTools.RESULT));

    private final ResearchService research = mock(ResearchService.class);
    private final HybridRetrievalService retrieval = mock(HybridRetrievalService.class);
    private final VectorDocumentService documents = mock(VectorDocumentService.class);
    private final McpAuditLog audit = mock(McpAuditLog.class);
    private final ResearchMcpTools tools = new ResearchMcpTools(research, retrieval, documents, audit, JSON,
            new McpProperties());

    @Test
    void exposesExactlyTheFourToolsWithInputSchemas() {
        var specs = tools.specifications();
        assertEquals(ResearchMcpTools.NAMES, Set.copyOf(specs.stream().map(spec -> spec.tool().name()).toList()));
        specs.forEach(spec -> assertEquals("object", spec.tool().inputSchema().type()));
    }

    @Test
    void toolsOutsideTheCallersGrantAreRejectedAndAudited() {
        CallToolResult result = call(READER, ResearchMcpTools.START, Map.of("question", "q"));

        assertTrue(result.isError());
        assertTrue(text(result).contains("无权调用"));
        verify(research, never()).start(anyString(), anyString());
        verify(audit).record(eq("reader"), eq(ResearchMcpTools.START), anyMap(), eq("DENIED"), anyLong(), isNull());
    }

    @Test
    void callsWithoutAnAuthenticatedCallerAreRejected() {
        var spec = spec(ResearchMcpTools.RESULT);
        CallToolResult result = spec.callHandler().apply(McpTransportContext.EMPTY,
                new CallToolRequest(ResearchMcpTools.RESULT, Map.of("turn_id", "t1")));

        assertTrue(result.isError());
        verify(audit).record(eq("-"), eq(ResearchMcpTools.RESULT), anyMap(), eq("UNAUTHENTICATED"), anyLong(), isNull());
    }

    @Test
    void startRunsInTheCallersOwnConversationAndReturnsTheTurn() throws Exception {
        when(research.start("pgvector 最新版本", "mcp:alpha:proj-1"))
                .thenReturn(Map.of("thread_id", "mcp:alpha:proj-1", "turn_id", "t1", "resume_status", "RUNNING"));

        JsonNode result = json(call(ALPHA, ResearchMcpTools.START,
                Map.of("question", " pgvector 最新版本 ", "conversation", "proj-1")));

        assertEquals("t1", result.path("turn_id").asText());
        assertEquals("RUNNING", result.path("status").asText());
        assertEquals("proj-1", result.path("conversation").asText());
        assertFalse(result.has("error"));
    }

    @Test
    void busyConversationReportsTheReasonInsteadOfATurn() throws Exception {
        when(research.start("q", "mcp:alpha:default")).thenReturn(Map.of("turn_id", "", "resume_status", "RUNNING",
                "execution_error", "此会话正在执行，请勿重复启动"));

        JsonNode result = json(call(ALPHA, ResearchMcpTools.START, Map.of("question", "q")));

        assertEquals("此会话正在执行，请勿重复启动", result.path("error").asText());
    }

    @Test
    void invalidArgumentsBecomeToolErrorsInsteadOfExceptions() {
        assertTrue(call(ALPHA, ResearchMcpTools.START, Map.of("question", "q", "conversation", "../other")).isError());
        assertTrue(call(ALPHA, ResearchMcpTools.START, Map.of()).isError());
        assertTrue(call(ALPHA, ResearchMcpTools.START, Map.of("question", "x".repeat(2001))).isError());
        assertTrue(call(ALPHA, ResearchMcpTools.RESULT, Map.of("turn_id", "a b")).isError());
        verify(research, never()).start(anyString(), anyString());
        verify(audit, org.mockito.Mockito.times(4)).record(eq("alpha"), anyString(), anyMap(), eq("INVALID"),
                anyLong(), anyString());
    }

    @Test
    void resultIsLookedUpInsideTheCallersNamespaceAndTrimmed() throws Exception {
        Map<String, Object> saved = Map.of(
                "answer", "Milvus 最新版本为 v3.0.5。[1]",
                "answer_sources", List.of(Map.of("id", "W-1", "kind", "WEB", "title", "Release Notes",
                        "url", "https://milvus.io/docs/release_notes.md", "internal", "x")),
                "research_findings", List.of(Map.of("webEvidence", "long page text")),
                "web_evidence", List.of("long page text"),
                "answer_unsupported_claims", 0, "answer_invalid_citations", 0, "tool_call_count", 7,
                "research_mode", "DEEP", "research_task_status", "COMPLETED", "execution_error", "");
        when(research.status("mcp:alpha:default", "t1"))
                .thenReturn(Map.of("resume_status", "COMPLETED", "turn_id", "t1", "result", saved));

        JsonNode result = json(call(ALPHA, ResearchMcpTools.RESULT, Map.of("turn_id", "t1")));

        assertEquals("COMPLETED", result.path("status").asText());
        assertEquals("Milvus 最新版本为 v3.0.5。[1]", result.path("answer").asText());
        assertEquals("https://milvus.io/docs/release_notes.md", result.path("sources").get(0).path("url").asText());
        assertFalse(result.path("sources").get(0).has("internal"));
        String text = result.toString();
        assertFalse(text.contains("long page text"), "findings and evidence stay on the server");
        assertEquals(7, result.path("tool_call_count").asInt());
    }

    @Test
    void runningResultReportsTheStage() throws Exception {
        when(research.status("mcp:alpha:default", "t1"))
                .thenReturn(Map.of("resume_status", "RUNNING", "next_node", "research_tasks", "tool_call_count", 3));

        JsonNode result = json(call(ALPHA, ResearchMcpTools.RESULT, Map.of("turn_id", "t1")));

        assertEquals("research_tasks", result.path("stage").asText());
        assertTrue(result.has("next"));
    }

    @Test
    void searchReturnsAtMostTopKShortExcerpts() throws Exception {
        List<HybridRetrievalService.RetrievalHit> hits = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            hits.add(new HybridRetrievalService.RetrievalHit("c" + i, "片段".repeat(400), "p" + i, "笔记 " + i,
                    "parent text", Map.of("sourceId", "notes-" + i), 0.5 - i * 0.01, List.of("vector")));
        }
        when(retrieval.search("pgvector")).thenReturn(new HybridRetrievalService.RetrievalResult(hits,
                Map.of("keyword", "timeout")));

        JsonNode result = json(call(ALPHA, ResearchMcpTools.SEARCH, Map.of("query", "pgvector", "top_k", 3)));

        assertEquals(3, result.path("hits").size());
        assertEquals("notes-0", result.path("hits").get(0).path("source_id").asText());
        assertEquals(ResearchMcpTools.MAX_EXCERPT + 1, result.path("hits").get(0).path("excerpt").asText().length());
        assertFalse(result.toString().contains("parent text"));
        assertTrue(result.path("warning").asText().contains("keyword"));
        assertTrue(call(ALPHA, ResearchMcpTools.SEARCH, Map.of("query", "pgvector", "top_k", 11)).isError());
        assertTrue(call(ALPHA, ResearchMcpTools.SEARCH, Map.of("query", "pgvector", "top_k", 2.5)).isError());
    }

    @Test
    void ingestValidatesTheSourceAndSizeBeforeWriting() throws Exception {
        assertTrue(call(ALPHA, ResearchMcpTools.INGEST, Map.of("source_id", "../etc", "content", "x")).isError());
        assertTrue(call(ALPHA, ResearchMcpTools.INGEST,
                Map.of("source_id", "notes", "content", "x".repeat(ResearchMcpTools.MAX_CONTENT + 1))).isError());
        verify(documents, never()).index(anyString(), anyString(), anyString());
        when(documents.index("notes-1", "LOCAL", "pgvector 支持 HNSW。")).thenReturn(1);

        JsonNode result = json(call(ALPHA, ResearchMcpTools.INGEST,
                Map.of("source_id", "notes-1", "content", "pgvector 支持 HNSW。")));

        assertEquals(1, result.path("chunk_count").asInt());
        verify(audit).record(eq("alpha"), eq(ResearchMcpTools.INGEST),
                argThat(arguments -> "pgvector 支持 HNSW。".equals(arguments.get("content"))), eq("OK"), anyLong(), isNull());
    }

    @Test
    void unexpectedFailuresReturnAGenericMessage() {
        when(research.status(anyString(), anyString())).thenThrow(new IllegalStateException("jdbc url secret"));

        CallToolResult result = call(ALPHA, ResearchMcpTools.RESULT, Map.of("turn_id", "t1"));

        assertTrue(result.isError());
        assertEquals("工具执行失败，请稍后重试", text(result));
        verify(audit).record(eq("alpha"), eq(ResearchMcpTools.RESULT), anyMap(), eq("FAILED"), anyLong(), anyString());
    }

    @Test
    void unknownToolNamesInTheClientConfigFailAtStartup() {
        McpProperties properties = new McpProperties();
        McpProperties.Client client = new McpProperties.Client();
        client.setId("alpha");
        client.setTools(List.of("delete_everything"));
        properties.setClients(List.of(client));

        assertThrows(IllegalStateException.class,
                () -> new ResearchMcpTools(research, retrieval, documents, audit, JSON, properties));
    }

    private CallToolResult call(McpCaller caller, String name, Map<String, Object> arguments) {
        return spec(name).callHandler().apply(McpTransportContext.create(Map.of(McpCaller.ATTRIBUTE, caller)),
                new CallToolRequest(name, arguments));
    }

    private io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification spec(String name) {
        return tools.specifications().stream().filter(spec -> spec.tool().name().equals(name)).findFirst().orElseThrow();
    }

    private static String text(CallToolResult result) {
        return ((TextContent) result.content().get(0)).text();
    }

    private static JsonNode json(CallToolResult result) throws Exception {
        assertFalse(result.isError(), text(result));
        return JSON.readTree(text(result));
    }
}