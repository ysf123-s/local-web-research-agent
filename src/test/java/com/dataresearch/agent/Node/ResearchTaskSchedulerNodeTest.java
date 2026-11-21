package com.dataresearch.agent.Node;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.dataresearch.agent.Node.ResearchPlanNode.ResearchTask;
import com.dataresearch.agent.service.ResearchTaskScheduler;
import com.dataresearch.agent.service.AiSearchService;
import com.dataresearch.agent.service.ResearchTaskScheduler.ResearchFinding;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ResearchTaskSchedulerNodeTest {

    private final ResearchTaskScheduler scheduler = mock(ResearchTaskScheduler.class);
    private final ResearchTaskSchedulerNode node = new ResearchTaskSchedulerNode(scheduler, new ObjectMapper());
    private final ResearchTask first = new ResearchTask("T1", "cost", "LOCAL_DATA", List.of(), "amount");
    private final ResearchTask second = new ResearchTask("T2", "calls", "LOCAL_DATA", List.of(), "count");
    private final List<ResearchTask> tasks = List.of(first, second);

    @Test
    void supportedApiFragmentReachesFinalEvidenceAndRemainsNotFetched() {
        var task = new ResearchTask("T1", "release date", "WEB", List.of(), "find date");
        var api = new AiSearchService.WebSource("official", "https://example.org/date",
                "The release date is September 29, 2026.", "");
        var finding = new ResearchFinding(task.id(), task.question(), "WEB", List.of(), task.successCriteria(),
                "SUCCEEDED", "SUPPORTED", "", List.of(), "", List.of(api), "", 0, 1, 0);
        when(scheduler.execute(List.of(task), "thread", "turn")).thenReturn(List.of(finding));

        var updates = node.apply(new OverAllState(Map.of("research_tasks", List.of(task),
                "thread_id", "thread", "turn_id", "turn")));

        assertEquals(1, updates.get("research_tasks_supported"));
        assertEquals(0, updates.get("research_tasks_unresolved"));
        assertEquals("OK", updates.get("web_status"));
        assertEquals(List.of(api), updates.get("web_evidence"));
        assertEquals("NOT_FETCHED", ((AiSearchService.WebSource) ((List<?>) updates.get("web_evidence"))
                .get(0)).fetchStatus());
    }

    @Test
    void confirmedPartOfAnUnresolvedTaskReachesFinalEvidenceWhileTheTaskStaysUnresolved() {
        var task = new ResearchTask("T1", "latest release and index types", "WEB", List.of(), "version, date, indexes");
        var indexes = new AiSearchService.WebSource("README", "https://github.com/pgvector/pgvector",
                "Supported index types are: HNSW, IVFFlat", "");
        var unrelated = new AiSearchService.WebSource("blog", "https://example.org/blog", "An old 0.8.0 post.", "");
        var finding = new ResearchFinding(task.id(), task.question(), "WEB", List.of(), task.successCriteria(),
                "SUCCEEDED", "INSUFFICIENT", "已确认索引类型，缺发布日期", List.of(), "", List.of(indexes, unrelated), "",
                0, 2, 0, List.of(indexes.evidenceId()));
        when(scheduler.execute(List.of(task), "thread", "turn")).thenReturn(List.of(finding));

        var updates = node.apply(new OverAllState(Map.of("research_tasks", List.of(task),
                "thread_id", "thread", "turn_id", "turn")));

        assertEquals(List.of(indexes), updates.get("web_evidence"));
        assertEquals(0, updates.get("research_tasks_supported"));
        assertEquals(1, updates.get("research_tasks_unresolved"));
        assertEquals("COMPLETED_WITH_GAPS", updates.get("research_task_status"));
    }

    @Test
    void executionFailuresPropagateWhileSupportedFindingsRemainAvailable() {
        for (String status : List.of("FAILED", "PARTIAL")) {
            when(scheduler.execute(tasks, "thread", "turn")).thenReturn(List.of(
                    finding(first, status, "NOT_EVALUATED", "任务执行超时（30000 ms）"),
                    finding(second, "SUCCEEDED", "SUPPORTED", "")));

            Map<String, Object> updates = node.apply(state());

            assertEquals("PARTIAL", updates.get("execution_status"));
            assertEquals("T1: 任务执行超时（30000 ms）", updates.get("execution_error"));
            assertEquals("COMPLETED_WITH_ERRORS", updates.get("research_task_status"));
            assertEquals(1, updates.get("research_tasks_supported"));
            assertEquals(1, updates.get("research_tasks_unresolved"));
        }
    }

    @Test
    void successfulRepairClearsThePreviousTaskExecutionFailure() {
        var failed = finding(first, "FAILED", "NOT_EVALUATED", "任务执行超时（30000 ms）");
        var supported = finding(second, "SUCCEEDED", "SUPPORTED", "");
        when(scheduler.execute(tasks, "thread", "turn")).thenReturn(List.of(failed, supported));
        Map<String, Object> initial = node.apply(state());
        assertEquals("PARTIAL", initial.get("execution_status"));

        var repair = new ResearchTaskScheduler.TaskRepair("T1", "cost refined");
        when(scheduler.repair(eq(tasks), anyList(), eq(List.of(repair)), eq("thread"), eq("turn")))
                .thenReturn(List.of(finding(first, "SUCCEEDED", "SUPPORTED", "任务执行超时（30000 ms）"),
                        supported));
        Map<String, Object> repairedState = new HashMap<>(state().data());
        repairedState.putAll(initial);
        repairedState.put("evidence_next", "REPAIR_TASKS");
        repairedState.put("task_repairs", List.of(repair));

        Map<String, Object> updates = node.apply(new OverAllState(repairedState));

        assertEquals("RUNNING", updates.get("execution_status"));
        assertEquals("", updates.get("execution_error"));
        assertEquals("COMPLETED", updates.get("research_task_status"));
        assertEquals(2, updates.get("research_tasks_supported"));
        assertEquals(0, updates.get("research_tasks_unresolved"));
        assertEquals(1, updates.get("research_repair_attempts"));
    }

    @Test
    void anEvidenceGapAloneDoesNotBecomeAnExecutionFailure() {
        when(scheduler.execute(tasks, "thread", "turn")).thenReturn(List.of(
                finding(first, "SUCCEEDED", "INSUFFICIENT", ""),
                finding(second, "SUCCEEDED", "SUPPORTED", "")));

        Map<String, Object> updates = node.apply(state());

        assertEquals("COMPLETED_WITH_GAPS", updates.get("research_task_status"));
        assertEquals("RUNNING", updates.get("execution_status"));
        assertEquals("", updates.get("execution_error"));
    }

    private OverAllState state() {
        return new OverAllState(Map.of("research_tasks", tasks, "thread_id", "thread", "turn_id", "turn"));
    }

    private ResearchFinding finding(ResearchTask task, String status, String evidenceStatus, String error) {
        return new ResearchFinding(task.id(), task.question(), task.source(), task.dependsOn(),
                task.successCriteria(), status, evidenceStatus, "", List.of(), "", List.of(), error, 1, 0);
    }
}
