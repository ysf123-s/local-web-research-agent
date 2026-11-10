package com.dataresearch.agent;

import org.springframework.ai.model.openai.autoconfigure.OpenAiAudioSpeechAutoConfiguration;
import org.springframework.ai.model.openai.autoconfigure.OpenAiAudioTranscriptionAutoConfiguration;
import org.springframework.ai.model.openai.autoconfigure.OpenAiImageAutoConfiguration;
import org.springframework.ai.model.openai.autoconfigure.OpenAiModerationAutoConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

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
        SpringApplication.run(DataResearchAgentApplication.class, args);
    }
}
