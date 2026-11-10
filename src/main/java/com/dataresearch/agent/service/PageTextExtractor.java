package com.dataresearch.agent.service;

/**
 * 通过第三方服务读取一个公开 URL，返回网页自身的原文，而不是模型生成的摘要。
 * 仅在直接使用 Jsoup 抓取失败后调用；
 * WebSourceCheckService 按 @Order 指定的顺序尝试可用的提取器。
 */
public interface PageTextExtractor {

    /** 记录到 WebSource.fetchedBy，例如 "tavily-extract"。 */
    String name();

    /** 判断是否已启用，并已配置密钥和端点。 */
    boolean isAvailable();

    /** 返回网页纯文本；无法读取 URL 时，抛出包含供应商失败原因的异常。 */
    String extract(String url, long timeLimitMillis);
}
