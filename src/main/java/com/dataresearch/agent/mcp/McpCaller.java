package com.dataresearch.agent.mcp;

import java.util.Set;

/** 通过 API Key 认证的 MCP 客户端；会话编号按客户端隔离，工具按 tools 授权。 */
public record McpCaller(String id, Set<String> tools) {

    /** 过滤器写入请求属性、传输层再放进 McpTransportContext 时使用的键。 */
    public static final String ATTRIBUTE = McpCaller.class.getName();

    public McpCaller {
        tools = Set.copyOf(tools);
    }
}