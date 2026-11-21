package com.dataresearch.agent.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.json.jackson.JacksonMcpJsonMapper;
import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.server.transport.WebMvcStatelessServerTransport;
import org.springframework.ai.mcp.server.common.autoconfigure.properties.McpServerStreamableHttpProperties;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

import java.util.List;
import java.util.Map;

/**
 * MCP Server 装配：无状态 Streamable HTTP（每次调用一个独立 POST，不保持会话），端点默认 /mcp。
 * 认证过滤器把关所有 MCP 路径；自定义传输层把过滤器认证出的客户端放进 McpTransportContext，供工具判断权限。
 */
@Configuration
public class McpServerConfig {

    @Bean
    public FilterRegistrationBean<McpAuthFilter> mcpAuthFilter(McpProperties properties) {
        FilterRegistrationBean<McpAuthFilter> registration = new FilterRegistrationBean<>(new McpAuthFilter(properties));
        // 也覆盖 SSE 模式的路径，防止协议配置被改后端点失去保护。
        registration.addUrlPatterns("/mcp", "/mcp/*", "/sse", "/sse/*");
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
        return registration;
    }

    @Bean
    @ConditionalOnProperty(prefix = "spring.ai.mcp.server", name = "protocol", havingValue = "STATELESS")
    public WebMvcStatelessServerTransport securedMcpTransport(
            @Qualifier("mcpServerObjectMapper") ObjectMapper mapper, McpServerStreamableHttpProperties http) {
        return WebMvcStatelessServerTransport.builder()
                .jsonMapper(new JacksonMcpJsonMapper(mapper))
                .messageEndpoint(http.getMcpEndpoint())
                .contextExtractor(request -> {
                    Object caller = request.servletRequest().getAttribute(McpCaller.ATTRIBUTE);
                    return caller == null ? McpTransportContext.EMPTY
                            : McpTransportContext.create(Map.of(McpCaller.ATTRIBUTE, caller));
                })
                .build();
    }

    @Bean
    public List<SyncToolSpecification> researchMcpToolSpecifications(ResearchMcpTools tools) {
        return tools.specifications();
    }
}