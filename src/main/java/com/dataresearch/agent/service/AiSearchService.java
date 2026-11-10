package com.dataresearch.agent.service;

import com.fasterxml.jackson.annotation.JsonIgnore;
import java.util.List;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** 供项目调用的 AI 网页搜索供应商接口。 */
public interface AiSearchService {

    AiSearchResult search(String query);

    /**
     * provider：实际提供本次搜索结果的供应商；
     * fallbackReason：跳过主供应商的原因，主供应商正常返回时为空。
     */
    record AiSearchResult(String answer, List<WebSource> sources, String provider, String fallbackReason) {
        public AiSearchResult(String answer, List<WebSource> sources) {
            this(answer, sources, "", "");
        }

        public AiSearchResult {
            answer = answer == null ? "" : answer;
            sources = sources == null ? List.of() : List.copyOf(sources);
            provider = provider == null ? "" : provider;
            fallbackReason = fallbackReason == null ? "" : fallbackReason;
        }

        public AiSearchResult servedBy(String provider, String fallbackReason) {
            return new AiSearchResult(answer, sources, provider, fallbackReason);
        }
    }

    /**
     *
     * @param title         // 标题
     * @param url
     * @param snippet       // 搜索引擎返回的摘要
     * @param publishedAt   // 网页发布，更新时间
     * @param content       // 爬虫抓取到的完整网页正文
     * @param fetchStatus   // 网页抓取状态，是 NOT_FETCHED 仅有摘要，FETCHED已有全文，还是FAILED抓取失败
     * @param fetchError    // 抓取失败原因
     * @param evidenceId    // 证据唯一指纹编号
     * @param fetchedBy     // 正文抓取的技术途径
     */
    record WebSource(String title, String url, String snippet, String publishedAt,
            String content, String fetchStatus, String fetchError, String evidenceId,
            String fetchedBy) {
        public WebSource(String title, String url, String snippet, String publishedAt) {
            this(title, url, snippet, publishedAt, "", "NOT_FETCHED", "", "", "");
        }

        public WebSource {
            title = title == null ? "" : title;
            url = url == null ? "" : url;
            snippet = snippet == null ? "" : snippet;
            publishedAt = publishedAt == null ? "" : publishedAt;
            content = content == null ? "" : content;
            fetchStatus = fetchStatus == null ? "NOT_FETCHED" : fetchStatus;
            fetchError = fetchError == null ? "" : fetchError;
            evidenceId = evidenceId == null ? "" : evidenceId;
            fetchedBy = fetchedBy == null ? "" : fetchedBy;
            if (!"FETCHED".equals(fetchStatus) && !url.isBlank() && !snippet.isBlank()) {
                evidenceId = evidenceId(url, snippet);
            }
        }

        public static WebSource verified(String title, String url, String snippet,
                String publishedAt, String content) {
            return verified(title, url, snippet, publishedAt, content, "");
        }

        public static WebSource verified(String title, String url, String snippet,
                String publishedAt, String content, String fetchedBy) {
            if (url == null || url.isBlank() || content == null || content.isBlank()) {
                throw new IllegalArgumentException("已验证来源必须包含 URL 和正文片段");
            }
            return new WebSource(title, url, snippet, publishedAt, content,
                    "FETCHED", "", evidenceId(url, content), fetchedBy);
        }

        public WebSource failed(String reason) {
            return new WebSource(title, url, snippet, publishedAt, "",
                    "FAILED", reason, "", "");
        }

        @JsonIgnore
        public boolean isVerified() {
            return "FETCHED".equals(fetchStatus) && !content.isBlank()
                    && !evidenceId.isBlank() && !url.isBlank();
        }

        /** 可读且带来源链接的资料；仍需由大模型判断相关性和充分性。 */
        @JsonIgnore
        public boolean hasEvidence() {
            return !url.isBlank() && !evidenceId.isBlank() && !evidenceText().isBlank();
        }

        @JsonIgnore
        public String evidenceText() {
            return isVerified() ? content : snippet;
        }

        @JsonIgnore
        public String evidenceOrigin() {
            return isVerified() ? "PAGE_CONTENT" : "SEARCH_API_FRAGMENT";
        }

        private static String evidenceId(String url, String content) {
            try {
                byte[] digest = MessageDigest.getInstance("SHA-256")
                        .digest((url + "\n" + content).getBytes(StandardCharsets.UTF_8));
                return "W-" + HexFormat.of().formatHex(digest, 0, 8);
            }
            catch (NoSuchAlgorithmException exception) {
                throw new IllegalStateException("SHA-256 不可用", exception);
            }
        }
    }
}

