package com.dataresearch.agent.Node;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.action.NodeAction;
import com.dataresearch.agent.service.AiSearchService;
import com.dataresearch.agent.service.HybridRetrievalService;
import com.dataresearch.agent.service.ResearchTaskScheduler;
import com.dataresearch.agent.service.ResearchTaskProgressStore;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 执行 DEEP 研究计划，并向后续节点提供结构化研究结果。 */
public final class ResearchTaskSchedulerNode implements NodeAction {

    private final ResearchTaskScheduler scheduler;
    private final ObjectMapper mapper;

    public ResearchTaskSchedulerNode(ResearchTaskScheduler scheduler, ObjectMapper mapper) {
        this.scheduler = scheduler;
        this.mapper = mapper;
    }

    @Override
    public Map<String, Object> apply(OverAllState state) {
        List<ResearchPlanNode.ResearchTask> tasks = readTasks(state.value("research_tasks", List.of()));
        String threadId = required(state, "thread_id");
        String turnId = required(state, "turn_id");
        // 区分初次执行和证据不足后的任务修复，复用图中已有的计划。
        boolean repairing = "REPAIR_TASKS".equals(state.value("evidence_next", "FINAL"));
        List<ResearchTaskScheduler.ResearchFinding> findings;
        try {
            if (repairing) {
                int attempts = Integer.parseInt(String.valueOf(state.value("research_repair_attempts", 0)));
                if (attempts >= 1) {
                    throw new IllegalStateException("整轮任务修复最多执行一次");
                }
                List<ResearchTaskScheduler.ResearchFinding> previous = readValues(
                        state.value("research_findings", List.of()), ResearchTaskScheduler.ResearchFinding.class);
                List<ResearchTaskScheduler.TaskRepair> repairs = readValues(
                        state.value("task_repairs", List.of()), ResearchTaskScheduler.TaskRepair.class);
                findings = scheduler.repair(tasks, previous, repairs, threadId, turnId);
            }
            else {
                findings = scheduler.execute(tasks, threadId, turnId);
            }
        }
        catch (RuntimeException exception) {
            if (exception instanceof ResearchTaskProgressStore.PersistenceFailure) throw exception;
            Map<String, Object> failure = new HashMap<>();
            failure.put("research_task_status", "FAILED");
            failure.put("research_findings", List.of());
            failure.put("supported_findings", List.of());
            failure.put("unresolved_findings", List.of());
            failure.put("research_tasks_completed", 0);
            failure.put("research_tasks_supported", 0);
            failure.put("research_tasks_unresolved", tasks.size());
            failure.put("retrieval_hits", List.of());
            failure.put("web_answer", "");
            failure.put("web_evidence", List.of());
            failure.put("web_sources", List.of());
            failure.put("web_status", "ERROR");
            failure.put("web_error", message(exception));
            failure.put("web_attempts", 0);
            failure.put("web_search_count", 0);
            failure.put("tool_call_count", 0);
            failure.put("research_repair_attempts", repairing ? 1 : 0);
            failure.put("task_repairs", List.of());
            failure.put("evidence_next", "FINAL");
            failure.put("execution_status", "FAILED");
            failure.put("execution_error", message(exception));
            return failure;
        }

        List<HybridRetrievalService.RetrievalHit> localEvidence = new ArrayList<>();
        List<AiSearchService.WebSource> webEvidence = new ArrayList<>();
        List<String> webAnswers = new ArrayList<>();
        List<ResearchTaskScheduler.ResearchFinding> supportedFindings = new ArrayList<>();
        List<ResearchTaskScheduler.ResearchFinding> unresolvedFindings = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        int toolCallCount = 0;
        int webSearchCount = 0;
        int sourceCheckCount = 0;
        boolean anyWebSuccess = false;
        boolean anyWebFailure = false;
        boolean anyTaskFailure = false;
        boolean anyEvidenceGap = false;

        // 有支持的任务汇入回答证据，其他任务保留为未解决项。
        for (ResearchTaskScheduler.ResearchFinding finding : findings) {
            if ("SUPPORTED".equals(finding.evidenceStatus())) {
                supportedFindings.add(finding);
                localEvidence.addAll(finding.localEvidence());
                webEvidence.addAll(finding.webEvidence().stream()
                        .filter(AiSearchService.WebSource::hasEvidence).toList());
                if (!finding.webAnswer().isBlank()) {
                    webAnswers.add(finding.taskId() + ": " + finding.webAnswer());
                }
            }
            else {
                unresolvedFindings.add(finding);
                // 验收确认了部分事实的资料也进入回答证据，让已确认的部分能被引用；缺口仍按未解决项说明。
                java.util.Set<String> confirmed = new java.util.HashSet<>(finding.confirmedEvidenceIds());
                if (!confirmed.isEmpty()) {
                    localEvidence.addAll(finding.localEvidence().stream()
                            .filter(hit -> confirmed.contains(hit.id())).toList());
                    webEvidence.addAll(finding.webEvidence().stream()
                            .filter(AiSearchService.WebSource::hasEvidence)
                            .filter(source -> confirmed.contains(source.evidenceId())).toList());
                }
            }
            if (!finding.error().isBlank()) {
                errors.add(finding.taskId() + ": " + finding.error());
            }
            toolCallCount += finding.localCallCount() + finding.webCallCount()
                    + finding.sourceCheckCallCount();
            sourceCheckCount += finding.sourceCheckCallCount();
            if (!finding.status().equals("SKIPPED")
                    && (finding.source().equals("WEB") || finding.source().equals("BOTH"))) {
                webSearchCount += finding.webCallCount();
                boolean hasWebEvidence = finding.webEvidence().stream()
                        .anyMatch(AiSearchService.WebSource::hasEvidence);
                anyWebSuccess |= hasWebEvidence;
                anyWebFailure |= finding.status().equals("FAILED")
                        || !hasWebEvidence;
            }
            anyTaskFailure |= finding.status().equals("FAILED")
                    || (finding.status().equals("PARTIAL") && !finding.error().isBlank());
            anyEvidenceGap |= finding.status().equals("SKIPPED")
                    || !"SUPPORTED".equals(finding.evidenceStatus());
        }

        Map<String, Object> updates = new HashMap<>();
        updates.put("research_repair_attempts", repairing ? 1 : 0);
        updates.put("task_repairs", List.of());
        updates.put("evidence_next", "FINAL");
        updates.put("research_task_status", anyTaskFailure ? "COMPLETED_WITH_ERRORS"
                : anyEvidenceGap ? "COMPLETED_WITH_GAPS" : "COMPLETED");
        updates.put("execution_status", anyTaskFailure ? "PARTIAL" : "RUNNING");
        updates.put("execution_error", anyTaskFailure ? String.join("; ", errors) : "");
        updates.put("research_findings", checkpointFindings(findings));
        updates.put("supported_findings", checkpointFindings(supportedFindings));
        updates.put("unresolved_findings", checkpointFindings(unresolvedFindings));
        updates.put("research_tasks_completed", findings.stream()
                .filter(finding -> !"SKIPPED".equals(finding.status()))
                .count());
        updates.put("research_tasks_supported", supportedFindings.size());
        updates.put("research_tasks_unresolved", unresolvedFindings.size());
        updates.put("retrieval_hits", localEvidence);
        updates.put("web_answer", String.join(System.lineSeparator() + System.lineSeparator(), webAnswers));
        updates.put("web_evidence", webEvidence);
        updates.put("web_sources", webEvidence);
        // DEEP 使用 research_repair_attempts 控制修复循环；这里仅标记已完成初次网页研究。
        updates.put("web_attempts", webSearchCount == 0 ? 0 : 1);
        updates.put("web_search_count", webSearchCount);
        updates.put("web_source_check_count", sourceCheckCount);
        updates.put("source_check_attempts", sourceCheckCount == 0 ? 0 : 1);
        updates.put("tool_call_count", toolCallCount);
        updates.put("web_status", webSearchCount == 0 ? "NOT_USED"
                : anyWebSuccess ? (anyWebFailure ? "PARTIAL" : "OK") : "ERROR");
        updates.put("web_error", String.join("; ", errors));
        updates.put("web_query", String.valueOf(state.value("search_query", "")));
        return updates;
    }

    private List<ResearchPlanNode.ResearchTask> readTasks(Object raw) {
        if (!(raw instanceof List<?> values) || values.isEmpty()) {
            throw new IllegalStateException("研究计划没有可执行任务");
        }
        return values.stream()
                .map(value -> mapper.convertValue(value, ResearchPlanNode.ResearchTask.class))
                .toList();
    }

    private String required(OverAllState state, String key) {
        String value = String.valueOf(state.value(key, ""));
        if (value.isBlank()) {
            throw new IllegalStateException("任务调度缺少 " + key);
        }
        return value;
    }

    private <T> List<T> readValues(Object raw, Class<T> type) {
        if (!(raw instanceof List<?> values)) {
            throw new IllegalStateException("任务修复状态必须为列表");
        }
        return values.stream().map(value -> mapper.convertValue(value, type)).toList();
    }

    private String message(RuntimeException exception) {
        return exception.getMessage() == null ? exception.getClass().getSimpleName() : exception.getMessage();
    }

    private List<Map<String, Object>> checkpointFindings(List<ResearchTaskScheduler.ResearchFinding> findings) {
        // Graph 1.1.2.3 从保存点恢复时，会把嵌套的 record 列表还原成 Map；因此将完整研究结果存为
        // JSON 数据，避免图状态克隆时混合使用有类型的 record 和无类型的证据数据。
        // 任务修复前，由 readValues 将这些数据转换回有类型的研究结果。
        return mapper.convertValue(findings, new TypeReference<List<Map<String, Object>>>() { });
    }

}
