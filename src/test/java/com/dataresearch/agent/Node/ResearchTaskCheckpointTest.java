package com.dataresearch.agent.Node;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.StateGraph;
import com.alibaba.cloud.ai.graph.serializer.StateSerializer;
import com.dataresearch.agent.service.AiSearchService.WebSource;
import com.dataresearch.agent.service.HybridRetrievalService.RetrievalHit;
import com.dataresearch.agent.service.ResearchTaskScheduler;
import com.dataresearch.agent.service.ResearchTaskScheduler.ResearchFinding;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ResearchTaskCheckpointTest {

    @Test
    void findingsSurviveFrameworkCheckpointRoundTrips() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        StateSerializer serializer = StateGraph.DEFAULT_JACKSON_SERIALIZER;
        ResearchTaskScheduler scheduler = mock(ResearchTaskScheduler.class);
        var task = new ResearchPlanNode.ResearchTask("T1", "query", "BOTH", List.of(), "criteria");
        var hit = new RetrievalHit("doc:parent:0:child:0", "local evidence", "doc:parent:0",
                "section", "parent evidence", Map.of("sourceId", "doc"), 0.9, List.of("dense"));
        var source = WebSource.verified("source", "https://example.com/source", "candidate", "",
                "web evidence");
        var finding = new ResearchFinding("T1", "query", "BOTH", List.of(), "criteria",
                "SUCCEEDED", "SUPPORTED", "", List.of(hit), "answer", List.of(source), "", 1, 1, 1);
        when(scheduler.execute(List.of(task), "thread", "turn")).thenReturn(List.of(finding));
        var node = new ResearchTaskSchedulerNode(scheduler, mapper);
        var state = new OverAllState(Map.of("research_tasks", List.of(task),
                "thread_id", "thread", "turn_id", "turn"));
        Map<String, Object> restored = node.apply(state);

        // PostgresSaver 再次写入前，研究图会先通过序列化器克隆状态。
        for (int round = 0; round < 3; round++) {
            Map<String, Object> checkpoint = restored;
            byte[] encoded = assertDoesNotThrow(() -> serializer.dataToBytes(checkpoint));
            restored = serializer.dataFromBytes(encoded);
        }
        var actual = mapper.convertValue(((List<?>) restored.get("research_findings")).get(0),
                ResearchFinding.class);
        assertEquals(finding, actual);
        assertEquals(hit, actual.localEvidence().get(0));
        assertEquals(source, actual.webEvidence().get(0));
        assertEquals(3, restored.get("tool_call_count"));
    }
}
