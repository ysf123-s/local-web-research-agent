package com.dataresearch.agent.mcp;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/** MCP 客户端与来源限制；没有配置客户端时，/mcp 的所有请求都返回 401。 */
@Component
@ConfigurationProperties(prefix = "research.mcp")
public class McpProperties {

    /** 允许调用的客户端：每个客户端一个 API Key（配置里只存 SHA-256）和可用的工具列表。 */
    private List<Client> clients = new ArrayList<>();
    /** 允许的 Origin。带其他 Origin 的请求返回 403，防止网页借 DNS 重绑定调用 MCP；命令行客户端不带 Origin。 */
    private List<String> allowedOrigins = new ArrayList<>();

    public List<Client> getClients() { return clients; }

    public void setClients(List<Client> clients) { this.clients = clients; }

    public List<String> getAllowedOrigins() { return allowedOrigins; }

    public void setAllowedOrigins(List<String> allowedOrigins) { this.allowedOrigins = allowedOrigins; }

    public static class Client {
        private String id;
        private String keySha256;
        private List<String> tools = new ArrayList<>();

        public String getId() { return id; }

        public void setId(String id) { this.id = id; }

        public String getKeySha256() { return keySha256; }

        public void setKeySha256(String keySha256) { this.keySha256 = keySha256; }

        public List<String> getTools() { return tools; }

        public void setTools(List<String> tools) { this.tools = tools; }
    }
}