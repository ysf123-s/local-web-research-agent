package com.dataresearch.agent.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.Set;
import java.util.concurrent.CancellationException;

/** 使用倒数排名融合，将向量检索排名与 PostgreSQL 词法检索排名合并。 */
@Service
public final class HybridRetrievalService {

    private static final int RRF_K = 60;

    private final VectorDocumentService vectorDocumentService;
    private final KeywordDocumentService keywordDocumentService;
    private final int denseTopK;
    private final int keywordTopK;
    private final int finalTopK;

    public HybridRetrievalService(
            VectorDocumentService vectorDocumentService,
            KeywordDocumentService keywordDocumentService,
            @Value("${research.retrieval.dense-top-k:8}") int denseTopK,
            @Value("${research.retrieval.keyword-top-k:8}") int keywordTopK,
            @Value("${research.retrieval.final-top-k:6}") int finalTopK) {
        this.vectorDocumentService = vectorDocumentService;
        this.keywordDocumentService = keywordDocumentService;
        this.denseTopK = requirePositive(denseTopK, "dense-top-k");
        this.keywordTopK = requirePositive(keywordTopK, "keyword-top-k");
        this.finalTopK = requirePositive(finalTopK, "final-top-k");
    }

    public RetrievalResult search(String query) {
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("query 不能为空");
        }
        requireNotInterrupted();

        // 两路分别检索：向量寻找语义相近内容，关键词寻找字面匹配内容。
        List<VectorDocumentService.SearchHit> denseHits = List.of();
        List<VectorDocumentService.SearchHit> keywordHits = List.of();
        Map<String, String> channelErrors = new LinkedHashMap<>();
        List<RuntimeException> failures = new ArrayList<>();
        try {
            denseHits = vectorDocumentService.search(query, denseTopK);
        }
        catch (RuntimeException exception) {
            recordFailure("DENSE", exception, channelErrors, failures);
        }
        requireNotInterrupted();
        try {
            keywordHits = keywordDocumentService.search(query, keywordTopK);
        }
        catch (RuntimeException exception) {
            recordFailure("KEYWORD", exception, channelErrors, failures);
        }
        requireNotInterrupted();
        // 单路失败仍可使用另一通道；两路都失败才终止本次检索。
        if (failures.size() == 2) {
            var failure = new IllegalStateException("本地混合检索失败: "
                    + new RetrievalResult(List.of(), channelErrors).errorSummary(), failures.get(0));
            failure.addSuppressed(failures.get(1));
            throw failure;
        }

        // 按父章节合并命中，避免同一章节的多个子片段重复占用名额。
        Map<String, MergedHit> merged = new HashMap<>();
        addRankedHits(merged, denseHits, "DENSE");
        addRankedHits(merged, keywordHits, "KEYWORD");

        List<RetrievalHit> hits = merged.values().stream()
                // 排名次
                .sorted(Comparator.comparingDouble(MergedHit::score).reversed()
                        .thenComparing(hit -> hit.representative().parentId()))
                // 只要前六个
                .limit(finalTopK)
                .map(MergedHit::toRetrievalHit)
                .toList();
        return new RetrievalResult(hits, channelErrors);
    }

    private void recordFailure(String channel, RuntimeException exception,
            Map<String, String> channelErrors, List<RuntimeException> failures) {
        if (Thread.currentThread().isInterrupted() || exception instanceof CancellationException) {
            throw exception;
        }
        channelErrors.put(channel, exception.getMessage() == null
                ? exception.getClass().getSimpleName() : exception.getMessage());
        failures.add(exception);
    }

    // 如果前端打断了这个对话，这里就会抛异常
    private void requireNotInterrupted() {
        if (Thread.currentThread().isInterrupted()) {
            throw new IllegalStateException("本地检索已中断");
        }
    }

    private void addRankedHits(
            Map<String, MergedHit> merged,
            List<VectorDocumentService.SearchHit> hits,
            String matchType) {
        for (int index = 0; index < hits.size(); index++) {
            VectorDocumentService.SearchHit hit = hits.get(index);
            String key = hit.parentId() == null || hit.parentId().isBlank()
                    ? hit.id()
                    : hit.parentId();
            MergedHit current = merged.computeIfAbsent(key, ignored -> new MergedHit(hit));
            // 按各通道中的排名计分，排名越靠前，贡献的分数越高。
            current.add(1.0 / (RRF_K + index + 1), matchType);
        }
    }

    private int requirePositive(int value, String name) {
        if (value < 1) {
            throw new IllegalArgumentException(name + " 必须大于 0");
        }
        return value;
    }

    private static final class MergedHit {
        private final VectorDocumentService.SearchHit representative;
        private final Set<String> matchTypes = new LinkedHashSet<>();
        private double score;

        private MergedHit(VectorDocumentService.SearchHit representative) {
            this.representative = representative;
        }

        private void add(double contribution, String matchType) {
            score += contribution;
            matchTypes.add(matchType);
        }

        private double score() {
            return score;
        }

        private VectorDocumentService.SearchHit representative() {
            return representative;
        }

        private RetrievalHit toRetrievalHit() {
            return new RetrievalHit(
                    representative.id(),
                    representative.text(),
                    representative.parentId(),
                    representative.parentTitle(),
                    representative.parentText(),
                    representative.metadata(),
                    score,
                    new ArrayList<>(matchTypes));
        }
    }

    /** 包含成功通道返回的证据，以及另一个通道发生故障时可查看的错误信息。 */
    public record RetrievalResult(List<RetrievalHit> hits, Map<String, String> channelErrors) {
        public RetrievalResult {
            hits = List.copyOf(hits);
            channelErrors = Collections.unmodifiableMap(new LinkedHashMap<>(channelErrors));
        }

        public boolean degraded() {
            return !channelErrors.isEmpty();
        }

        public String errorSummary() {
            return channelErrors.entrySet().stream()
                    .map(entry -> entry.getKey() + ": " + entry.getValue())
                    .collect(java.util.stream.Collectors.joining("; "));
        }

        public Object toolResult() {
            return degraded() ? Map.of("hits", hits, "channelErrors", channelErrors) : hits;
        }
    }

    public record RetrievalHit(
            String id,
            String text,
            String parentId,
            String parentTitle,
            String parentText,
            Map<String, Object> metadata,
            double fusionScore,
            List<String> matchTypes) {
    }
}
