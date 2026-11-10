package com.dataresearch.agent.prompt;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ConcurrentHashMap;

public final class PromptLoader {

    private static final String PROMPT_PATH_PREFIX = "prompts/";

    private static final ConcurrentHashMap<String, String> PROMPT_CACHE = new ConcurrentHashMap<>();

    private PromptLoader() {
    }

    public static String load(String promptName) {
        return PROMPT_CACHE.computeIfAbsent(promptName, PromptLoader::loadFromClasspath);
    }

    private static String loadFromClasspath(String promptName) {
        String path = PROMPT_PATH_PREFIX + promptName + ".txt";
        try (InputStream inputStream = PromptLoader.class.getClassLoader().getResourceAsStream(path)) {
            if (inputStream == null) {
                throw new IllegalStateException("提示词文件不存在: " + path);
            }
            return new String(inputStream.readAllBytes(), StandardCharsets.UTF_8);
        }
        catch (IOException exception) {
            throw new IllegalStateException("读取提示词文件失败: " + path, exception);
        }
    }
}
