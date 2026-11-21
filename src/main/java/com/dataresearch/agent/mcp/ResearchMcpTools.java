package com.dataresearch.agent.mcp;

import com.dataresearch.agent.service.HybridRetrievalService;
import com.dataresearch.agent.service.ResearchService;
import com.dataresearch.agent.service.VectorDocumentService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.jackson.JacksonMcpJsonMapper;
import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 通过 MCP 对外提供的研究工具。研究要跑几分钟，所以拆成 start_research（立即返回 turn_id）和
 * get_research_result（查询进度与带来源的回答）。每个工具调用都先检查客户端是否获准使用该工具，
 * 会话编号按客户端加前缀隔离，并写一条审计记录。写入类工具 ingest_source 只有显式授权的客户端能用。
 */
@Component
public class ResearchMcpTools {

    private static final Logger log = LoggerFactory.getLogger(ResearchMcpTools.class);

    static final String START = "start_research";
    static final String RESULT = "get_research_result";
    static final String SEARCH = "search_local_sources";
    static final String INGEST = "ingest_source";
    static final Set<String> NAMES = Set.of(START, RESULT, SEARCH, INGEST);

    private static final Pattern CONVERSATION = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private static final Pattern TURN = Pattern.compile("[A-Za-z0-9-]{1,64}");
    private static final Pattern SOURCE_ID = Pattern.compile("[A-Za-z0-9._:-]{1,128}");
    private static final Pattern SOURCE_TYPE = Pattern.compile("[A-Z_]{1,16}");
    static final int MAX_QUESTION = 2000;
    static final int MAX_QUERY = 500;
    static final int MAX_CONTENT = 200_000;
    static final int MAX_EXCERPT = 600;

    private static final String START_SCHEMA = """
            {"type":"object","properties":{
              "question":{"type":"string","description":"研究问题，最多 2000 字"},
              "conversation":{"type":"string","description":"会话名：同名会话共享上下文，默认 default；只能用字母、数字、下划线、连字符"}},
             "required":["question"]}""";
    private static final String RESULT_SCHEMA = """
            {"type":"object","properties":{
              "turn_id":{"type":"string","description":"start_research 返回的 turn_id"},
              "conversation":{"type":"string","description":"启动时用的会话名，默认 default"}},
             "required":["turn_id"]}""";
    private static final String SEARCH_SCHEMA = """
            {"type":"object","properties":{
              "query":{"type":"string","description":"检索词，最多 500 字"},
              "top_k":{"type":"integer","minimum":1,"maximum":10,"description":"返回条数，默认 5"}},
             "required":["query"]}""";
    private static final String INGEST_SCHEMA = """
            {"type":"object","properties":{
              "source_id":{"type":"string","description":"资料编号，相同编号再次导入会覆盖"},
              "content":{"type":"string","description":"资料纯文本，最多 200000 字"},
              "source_type":{"type":"string","description":"资料类型，默认 LOCAL"}},
             "required":["source_id","content"]}""";

    @FunctionalInterface
    interface Handler {
        Map<String, Object> handle(McpCaller caller, Map<String, Object> arguments);
    }

    private final ResearchService research;
    private final HybridRetrievalService retrieval;
    private final VectorDocumentService documents;
    private final McpAuditLog audit;
    private final ObjectMapper json;
    private final McpJsonMapper mcpJson;

    public ResearchMcpTools(ResearchService research, HybridRetrievalService retrieval,
            VectorDocumentService documents, McpAuditLog audit, ObjectMapper json, McpProperties properties) {
        for (McpProperties.Client client : properties.getClients()) {
            for (String tool : client.getTools()) {
                if (!NAMES.contains(tool)) {
                    throw new IllegalStateException("research.mcp.clients[" + client.getId() + "].tools 含未知工具: " + tool);
                }
            }
        }
        this.research = research;
        this.retrieval = retrieval;
        this.documents = documents;
        this.audit = audit;
        this.json = json;
        this.mcpJson = new JacksonMcpJsonMapper(json);
    }

    public List<SyncToolSpecification> specifications() {
        return List.of(
                tool(START, "启动一次研究，立即返回 turn_id；研究在后台执行（通常 1–5 分钟），"
                        + "之后用 get_research_result 查询进度和带来源的回答。", START_SCHEMA, this::start),
                tool(RESULT, "查询 start_research 启动的研究：进行中时返回当前阶段和工具调用数，"
                        + "完成后返回回答、引用来源和证据检查结果。", RESULT_SCHEMA, this::result),
                tool(SEARCH, "在本地资料库中检索（向量与关键词混合检索），返回相关片段和来源。", SEARCH_SCHEMA, this::search),
                tool(INGEST, "把一段纯文本资料导入本地资料库（分块并向量化）。写入操作，需单独授权。", INGEST_SCHEMA,
                        this::ingest));
    }

    private SyncToolSpecification tool(String name, String description, String schema, Handler handler) {
        Tool tool = Tool.builder().name(name).description(description).inputSchema(mcpJson, schema).build();
        return SyncToolSpecification.builder().tool(tool)
                .callHandler((context, request) -> call(name, context, request.arguments(), handler))
                .build();
    }

    /** 所有工具共用：认证结果检查、工具授权、参数错误与异常处理、审计。 */
    CallToolResult call(String name, McpTransportContext context, Map<String, Object> arguments, Handler handler) {
        long start = System.nanoTime();
        Object value = context == null ? null : context.get(McpCaller.ATTRIBUTE);
        McpCaller caller = value instanceof McpCaller found ? found : null;
        Map<String, Object> args = arguments == null ? Map.of() : arguments;
        String outcome = "OK";
        String error = null;
        try {
            if (caller == null) {
                outcome = "UNAUTHENTICATED";
                return failure("未认证的调用");
            }
            if (!caller.tools().contains(name)) {
                outcome = "DENIED";
                return failure("当前客户端无权调用 " + name);
            }
            return success(handler.handle(caller, args));
        }
        catch (IllegalArgumentException invalid) {
            outcome = "INVALID";
            error = invalid.getMessage();
            return failure(error);
        }
        catch (RuntimeException exception) {
            outcome = "FAILED";
            error = exception.toString();
            log.warn("MCP 工具 {} 执行失败 client={}: {}", name, caller == null ? "-" : caller.id(), error);
            return failure("工具执行失败，请稍后重试");
        }
        finally {
            audit.record(caller == null ? "-" : caller.id(), name, args, outcome,
                    (System.nanoTime() - start) / 1_000_000, error);
        }
    }

    private Map<String, Object> start(McpCaller caller, Map<String, Object> arguments) {
        String question = text(arguments, "question", MAX_QUESTION, null);
        String conversation = conversation(arguments);
        Map<String, Object> started = research.start(question, threadId(caller, conversation));
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("conversation", conversation);
        view.put("turn_id", started.getOrDefault("turn_id", ""));
        view.put("status", started.getOrDefault("resume_status", ""));
        String problem = String.valueOf(started.getOrDefault("execution_error", ""));
        if (!problem.isBlank()) view.put("error", problem);
        else view.put("next", "研究已在后台开始，稍后用 get_research_result 查询");
        return view;
    }

    private Map<String, Object> result(McpCaller caller, Map<String, Object> arguments) {
        String turnId = text(arguments, "turn_id", 64, null);
        if (!TURN.matcher(turnId).matches()) throw new IllegalArgumentException("turn_id 格式不正确");
        String conversation = conversation(arguments);
        // 线程编号带客户端前缀：别的客户端的 turn_id 在这里查不到。
        Map<String, Object> status = research.status(threadId(caller, conversation), turnId);
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("conversation", conversation);
        view.put("turn_id", turnId);
        String state = String.valueOf(status.getOrDefault("resume_status", ""));
        view.put("status", state);
        if ("COMPLETED".equals(state) && status.get("result") instanceof Map<?, ?> result) {
            view.put("answer", result.get("answer"));
            view.put("sources", sources(result.get("answer_sources")));
            view.put("research_mode", result.get("research_mode"));
            view.put("task_status", result.get("research_task_status"));
            view.put("unsupported_claims", result.get("answer_unsupported_claims"));
            view.put("invalid_citations", result.get("answer_invalid_citations"));
            view.put("tool_call_count", result.get("tool_call_count"));
            String failure = String.valueOf(result.get("execution_error") == null ? "" : result.get("execution_error"));
            if (!failure.isBlank()) view.put("error", failure);
            return view;
        }
        view.put("stage", status.getOrDefault("next_node", ""));
        view.put("tool_call_count", status.getOrDefault("tool_call_count", 0));
        for (String key : List.of("execution_error", "resume_error")) {
            Object problem = status.get(key);
            if (problem != null && !String.valueOf(problem).isBlank()) view.put("error", problem);
        }
        if ("RUNNING".equals(state)) view.put("next", "研究仍在进行，稍后再查询");
        return view;
    }

    private Map<String, Object> search(McpCaller caller, Map<String, Object> arguments) {
        String query = text(arguments, "query", MAX_QUERY, null);
        int topK = integer(arguments, "top_k", 5, 1, 10);
        HybridRetrievalService.RetrievalResult found = retrieval.search(query);
        List<Map<String, Object>> hits = new ArrayList<>();
        for (HybridRetrievalService.RetrievalHit hit : found.hits()) {
            if (hits.size() == topK) break;
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("chunk_id", hit.id());
            Object sourceId = hit.metadata() == null ? null : hit.metadata().get("sourceId");
            if (sourceId != null) item.put("source_id", sourceId);
            item.put("title", hit.parentTitle());
            String text = hit.text() == null ? "" : hit.text();
            item.put("excerpt", text.length() > MAX_EXCERPT ? text.substring(0, MAX_EXCERPT) + "…" : text);
            item.put("score", hit.fusionScore());
            item.put("matched_by", hit.matchTypes());
            hits.add(item);
        }
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("query", query);
        view.put("hits", hits);
        if (found.degraded()) view.put("warning", "部分检索通道失败：" + found.errorSummary());
        return view;
    }

    private Map<String, Object> ingest(McpCaller caller, Map<String, Object> arguments) {
        String sourceId = text(arguments, "source_id", 128, null);
        if (!SOURCE_ID.matcher(sourceId).matches()) throw new IllegalArgumentException("source_id 只能用字母、数字和 ._:-");
        String content = text(arguments, "content", MAX_CONTENT, null);
        String sourceType = text(arguments, "source_type", 16, "LOCAL");
        if (!SOURCE_TYPE.matcher(sourceType).matches()) throw new IllegalArgumentException("source_type 只能用大写字母和下划线");
        int chunks = documents.index(sourceId, sourceType, content);
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("source_id", sourceId);
        view.put("chunk_count", chunks);
        return view;
    }

    private static String threadId(McpCaller caller, String conversation) {
        return "mcp:" + caller.id() + ":" + conversation;
    }

    private static String conversation(Map<String, Object> arguments) {
        String conversation = text(arguments, "conversation", 64, "default");
        if (!CONVERSATION.matcher(conversation).matches()) {
            throw new IllegalArgumentException("conversation 只能用字母、数字、下划线和连字符，最多 64 个");
        }
        return conversation;
    }

    private static List<Map<String, Object>> sources(Object value) {
        List<Map<String, Object>> sources = new ArrayList<>();
        if (!(value instanceof List<?> items)) return sources;
        for (Object item : items) {
            if (!(item instanceof Map<?, ?> source)) continue;
            Map<String, Object> view = new LinkedHashMap<>();
            for (String key : List.of("id", "kind", "title", "url")) {
                if (source.get(key) != null) view.put(key, source.get(key));
            }
            sources.add(view);
        }
        return sources;
    }

    private static String text(Map<String, Object> arguments, String key, int maxLength, String fallback) {
        Object value = arguments.get(key);
        if (value == null || (value instanceof String blank && blank.isBlank())) {
            if (fallback != null) return fallback;
            throw new IllegalArgumentException("缺少参数 " + key);
        }
        if (!(value instanceof String text)) throw new IllegalArgumentException(key + " 必须是字符串");
        String trimmed = text.trim();
        if (trimmed.length() > maxLength) throw new IllegalArgumentException(key + " 超过 " + maxLength + " 字");
        return trimmed;
    }

    private static int integer(Map<String, Object> arguments, String key, int fallback, int min, int max) {
        Object value = arguments.get(key);
        if (value == null) return fallback;
        if (!(value instanceof Number number) || number.doubleValue() != Math.rint(number.doubleValue())) {
            throw new IllegalArgumentException(key + " 必须是整数");
        }
        int result = number.intValue();
        if (result < min || result > max) throw new IllegalArgumentException(key + " 需在 " + min + "–" + max + " 之间");
        return result;
    }

    private CallToolResult success(Map<String, Object> value) {
        try {
            return CallToolResult.builder().addTextContent(json.writeValueAsString(value)).isError(false).build();
        }
        catch (JsonProcessingException exception) {
            throw new IllegalStateException("无法序列化工具结果", exception);
        }
    }

    private static CallToolResult failure(String message) {
        return CallToolResult.builder().addTextContent(message).isError(true).build();
    }
}