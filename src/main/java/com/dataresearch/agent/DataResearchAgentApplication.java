package com.dataresearch.agent;

import org.springframework.ai.model.openai.autoconfigure.OpenAiAudioSpeechAutoConfiguration;
import org.springframework.ai.model.openai.autoconfigure.OpenAiAudioTranscriptionAutoConfiguration;
import org.springframework.ai.model.openai.autoconfigure.OpenAiImageAutoConfiguration;
import org.springframework.ai.model.openai.autoconfigure.OpenAiModerationAutoConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

import java.util.Map;

// 本项目只用 chat 与 embedding。OpenAI starter 默认还会装配语音/图片/审核模型，
// 它们只读顶层 spring.ai.openai.api-key，而本项目按模型分别配置 key，不排除会在启动时报缺 key。
@SpringBootApplication(exclude = {
        OpenAiAudioSpeechAutoConfiguration.class,
        OpenAiAudioTranscriptionAutoConfiguration.class,
        OpenAiImageAutoConfiguration.class,
        OpenAiModerationAutoConfiguration.class
})
public class DataResearchAgentApplication {

    public static void main(String[] args) {
        SpringApplication application = new SpringApplication(DataResearchAgentApplication.class);
        application.setDefaultProperties(defaultProperties());
        application.run(args);
    }

    /**
     * 最低优先级的默认配置，配置文件可覆盖。MCP 用无状态 Streamable HTTP：每次工具调用一个独立 POST，
     * 不保持会话；关闭注解扫描，只暴露 McpServerConfig 里经过认证和审计的工具。
     */
    static Map<String, Object> defaultProperties() {
        return Map.of(
                "spring.ai.mcp.server.protocol", "STATELESS",
                "spring.ai.mcp.server.name", "local-research-agent",
                "spring.ai.mcp.server.version", "1.0.0",
                "spring.ai.mcp.server.annotation-scanner.enabled", "false");
    }
}
