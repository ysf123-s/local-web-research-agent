package com.dataresearch.agent.service;

import java.util.ArrayList;
import java.util.List;

/** 检查证据是否达到最低可用要求，不判断语义相关性或任务的 successCriteria（成功条件）。 */
public final class ResearchTaskEvidenceCheck {

    public Assessment assess(String source, String executionStatus,
            List<HybridRetrievalService.RetrievalHit> localEvidence,
            List<AiSearchService.WebSource> webEvidence) {
        if (!"SUCCEEDED".equals(executionStatus) && !"PARTIAL".equals(executionStatus)) {
            return new Assessment("NOT_EVALUATED", "检索任务未成功执行");
        }

        boolean hasLocal = localEvidence != null && localEvidence.stream().anyMatch(hit ->
                hit != null && (hasText(hit.text()) || hasText(hit.parentText())));
        boolean hasWeb = webEvidence != null && webEvidence.stream().anyMatch(item ->
                item != null && item.hasEvidence());
        List<String> gaps = new ArrayList<>();
        switch (source) {
            case "LOCAL_DATA" -> {
                if (!hasLocal) gaps.add("本地检索没有返回可读取的文本");
            }
            case "WEB" -> {
                if (!hasWeb) gaps.add("网页搜索没有返回带来源链接的可读内容片段");
            }
            case "BOTH" -> {
                if (!hasLocal) gaps.add("本地检索没有返回可读取的文本");
                if (!hasWeb) gaps.add("网页搜索没有返回带来源链接的可读内容片段");
            }
            default -> throw new IllegalArgumentException("未知研究来源: " + source);
        }
        return gaps.isEmpty()
                ? new Assessment("PRESENT", "")
                : new Assessment("INSUFFICIENT", String.join("；", gaps));
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    public record Assessment(String status, String reason) {
    }
}
