package com.dataresearch.agent.mcp;

import com.dataresearch.agent.mapper.McpAuditMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * MCP 调用审计：每次工具调用记一行（客户端、工具、参数摘要、结果、耗时、错误）。
 * 参数只存摘要：长文本截断，资料正文只记长度。写审计失败只记日志，不影响工具调用本身。
 */
@Component
public class McpAuditLog {

    private static final Logger log = LoggerFactory.getLogger(McpAuditLog.class);
    static final int MAX_VALUE = 200;

    private final McpAuditMapper mapper;
    private final ObjectMapper json;

    public McpAuditLog(McpAuditMapper mapper, ObjectMapper json) {
        this.mapper = mapper;
        this.json = json;
    }

    public void record(String clientId, String tool, Map<String, Object> arguments, String outcome,
            long durationMillis, String error) {
        try {
            mapper.insert(clientId, tool, json.writeValueAsString(summarize(arguments)), outcome, durationMillis,
                    error == null || error.length() <= 500 ? error : error.substring(0, 500));
        }
        catch (Exception exception) {
            log.warn("MCP 审计写入失败 client={} tool={} outcome={}: {}", clientId, tool, outcome, exception.toString());
        }
    }

    static Map<String, Object> summarize(Map<String, Object> arguments) {
        Map<String, Object> summary = new LinkedHashMap<>();
        if (arguments == null) return summary;
        arguments.forEach((key, value) -> {
            if (value == null) return;
            if ("content".equals(key)) {
                summary.put(key, String.valueOf(value).length() + " chars");
            }
            else if (value instanceof Number || value instanceof Boolean) {
                summary.put(key, value);
            }
            else {
                String text = String.valueOf(value);
                summary.put(key, text.length() > MAX_VALUE ? text.substring(0, MAX_VALUE) + "…" : text);
            }
        });
        return summary;
    }
}