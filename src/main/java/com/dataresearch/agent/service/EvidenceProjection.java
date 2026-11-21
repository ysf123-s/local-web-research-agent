package com.dataresearch.agent.service;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 为判断模型和回答模型构建仅包含证据的视图。 */
public final class EvidenceProjection {

    private EvidenceProjection() {
    }

    /** 每个有编号的本地命中在模型输入中只保留一次；没有编号的观察内容仍予保留。 */
    public static List<HybridRetrievalService.RetrievalHit> localEvidence(Object raw, ObjectMapper mapper) {
        List<HybridRetrievalService.RetrievalHit> result = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        if (!(raw instanceof List<?> values)) return result;
        for (Object value : values) {
            HybridRetrievalService.RetrievalHit hit = mapper.convertValue(
                    value, HybridRetrievalService.RetrievalHit.class);
            if (hit == null) continue;
            if (hit.id() == null || hit.id().isBlank() || seen.add(hit.id())) result.add(hit);
        }
        return result;
    }

    public static List<Map<String, String>> citableWeb(Object raw, ObjectMapper mapper) {
        List<Map<String, String>> result = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        if (!(raw instanceof List<?> values)) return result;
        for (Object value : values) {
            AiSearchService.WebSource source = mapper.convertValue(value, AiSearchService.WebSource.class);
            if (source == null || !source.hasEvidence() || !seen.add(source.evidenceId())) continue;
            result.add(Map.of(
                    "evidenceId", source.evidenceId(),
                    "title", source.title(),
                    "url", source.url(),
                    "content", source.evidenceText(),
                    "publishedAt", source.publishedAt(),
                    "evidenceOrigin", source.evidenceOrigin(),
                    "fetchStatus", source.fetchStatus(),
                    "fetchedBy", source.fetchedBy()));
        }
        return result;
    }

    /** 保留只有 URL 的候选来源，以及可读的 API 或网页证据，供路由选择和评估使用。 */
    public static List<Map<String, String>> candidateWeb(Object raw, ObjectMapper mapper) {
        List<Map<String, String>> result = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        if (!(raw instanceof List<?> values)) return result;
        for (Object value : values) {
            AiSearchService.WebSource source = mapper.convertValue(value, AiSearchService.WebSource.class);
            if (source == null || source.url().isBlank()) continue;
            String key = source.hasEvidence() ? "ID:" + source.evidenceId() : "URL:" + source.url();
            if (!seen.add(key)) continue;
            Map<String, String> view = new LinkedHashMap<>();
            view.put("title", source.title());
            view.put("url", source.url());
            view.put("snippet", source.isVerified() ? source.snippet() : "");
            view.put("publishedAt", source.publishedAt());
            view.put("fetchStatus", source.fetchStatus());
            view.put("fetchError", source.fetchError());
            view.put("content", source.hasEvidence() ? source.evidenceText() : "");
            view.put("evidenceId", source.hasEvidence() ? source.evidenceId() : "");
            view.put("evidenceOrigin", source.hasEvidence() ? source.evidenceOrigin() : "");
            result.add(view);
        }
        return result;
    }

    /** 记录任务与证据之间的引用关系；正文只存放在顶层证据列表中。 */
    public static List<Map<String, Object>> supportedFindings(Object raw, ObjectMapper mapper) {
        List<Map<String, Object>> result = new ArrayList<>();
        if (!(raw instanceof List<?> values)) return result;
        for (Object value : values) {
            ResearchTaskScheduler.ResearchFinding finding = mapper.convertValue(
                    value, ResearchTaskScheduler.ResearchFinding.class);
            if (finding == null || !"SUPPORTED".equals(finding.evidenceStatus())) continue;
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("taskId", finding.taskId());
            view.put("question", finding.question());
            view.put("successCriteria", finding.successCriteria());
            view.put("status", finding.status());
            view.put("evidenceStatus", finding.evidenceStatus());
            view.put("localEvidenceIds", finding.localEvidence().stream()
                    .filter(java.util.Objects::nonNull)
                    .map(HybridRetrievalService.RetrievalHit::id)
                    .filter(id -> id != null && !id.isBlank()).distinct().toList());
            view.put("webEvidenceIds", finding.webEvidence().stream()
                    .filter(java.util.Objects::nonNull).filter(AiSearchService.WebSource::hasEvidence)
                    .map(AiSearchService.WebSource::evidenceId).distinct().toList());
            result.add(view);
        }
        return result;
    }

    public static List<Map<String, String>> unresolvedFindings(Object raw, ObjectMapper mapper) {
        List<Map<String, String>> result = new ArrayList<>();
        if (!(raw instanceof List<?> values)) return result;
        for (Object value : values) {
            ResearchTaskScheduler.ResearchFinding finding = mapper.convertValue(
                    value, ResearchTaskScheduler.ResearchFinding.class);
            if (finding == null) continue;
            result.add(Map.of(
                    "taskId", finding.taskId(),
                    "question", finding.question(),
                    "status", finding.status(),
                    "evidenceStatus", finding.evidenceStatus(),
                    "evidenceGap", finding.evidenceGap(),
                    "error", finding.error(),
                    "confirmedEvidenceIds", String.join(", ", finding.confirmedEvidenceIds())));
        }
        return result;
    }
}
