package com.dataresearch.agent.Node;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.dataresearch.agent.context.ConversationEventStore;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static com.dataresearch.agent.support.ChatResponses.of;
import static org.mockito.Mockito.when;

class ResearchPlanNodeTest {

    @Test
    void acceptsAValidDeepPlanAndWritesItToStateUpdates() {
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        ChatClient client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        OverAllState state = mock(OverAllState.class);
        when(builder.build()).thenReturn(client);
        when(client.prompt().user(anyString()).call().chatResponse()).thenReturn(of("""
                {
                  "goal": "比较方案并结合本地需求给出建议",
                  "tasks": [
                    {
                      "id": "T1",
                      "question": "项目当前需要哪些能力？",
                      "source": "LOCAL_DATA",
                      "dependsOn": [],
                      "successCriteria": "找到项目设计和代码中的明确需求"
                    },
                    {
                      "id": "T2",
                      "question": "候选方案各自有哪些优缺点？",
                      "source": "WEB",
                      "dependsOn": [],
                      "successCriteria": "至少有两个可靠来源支持比较"
                    }
                  ]
                }
                """));
        when(state.value("route", "")).thenReturn("BOTH");
        when(state.value("research_mode", "")).thenReturn("DEEP");
        when(state.value("input", "")).thenReturn("选择方案");
        when(state.value("search_query", "")).thenReturn("比较候选方案");

        ResearchPlanNode node = new ResearchPlanNode(builder, mock(ConversationEventStore.class));

        var updates = node.apply(state);

        assertEquals("READY", updates.get("research_plan_status"));
        assertEquals("比较方案并结合本地需求给出建议", updates.get("research_goal"));
        assertEquals(2, updates.get("research_task_count"));
        assertEquals(2, ((List<?>) updates.get("research_tasks")).size());
    }

    @Test
    void rejectsAPlanWithTooManyTasks() {
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        ChatClient client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        OverAllState state = mock(OverAllState.class);
        when(builder.build()).thenReturn(client);
        when(client.prompt().user(anyString()).call().chatResponse()).thenReturn(of("""
                {
                  "goal": "goal",
                  "tasks": [
                    {"id":"T1","question":"q","source":"WEB","dependsOn":[],"successCriteria":"c"},
                    {"id":"T2","question":"q","source":"WEB","dependsOn":[],"successCriteria":"c"},
                    {"id":"T3","question":"q","source":"WEB","dependsOn":[],"successCriteria":"c"},
                    {"id":"T4","question":"q","source":"WEB","dependsOn":[],"successCriteria":"c"},
                    {"id":"T5","question":"q","source":"WEB","dependsOn":[],"successCriteria":"c"}
                  ]
                }
                """));
        when(state.value("route", "")).thenReturn("WEB");
        when(state.value("research_mode", "")).thenReturn("DEEP");
        when(state.value("input", "")).thenReturn("复杂问题");
        when(state.value("search_query", "")).thenReturn("研究问题");

        ResearchPlanNode node = new ResearchPlanNode(builder, mock(ConversationEventStore.class));

        assertThrows(IllegalStateException.class, () -> node.apply(state));
    }

    @Test
    void rejectsADeepPlanWithOnlyOneTask() {
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        ChatClient client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        OverAllState state = mock(OverAllState.class);
        when(builder.build()).thenReturn(client);
        when(client.prompt().user(anyString()).call().chatResponse()).thenReturn(of("""
                {
                  "goal": "研究一个主题",
                  "tasks": [
                    {
                      "id": "T1",
                      "question": "研究该主题的主要事实",
                      "source": "WEB",
                      "dependsOn": [],
                      "successCriteria": "找到可核验的来源"
                    }
                  ]
                }
                """));
        when(state.value("route", "")).thenReturn("WEB");
        when(state.value("research_mode", "")).thenReturn("DEEP");
        when(state.value("input", "")).thenReturn("复杂问题");
        when(state.value("search_query", "")).thenReturn("研究问题");

        ResearchPlanNode node = new ResearchPlanNode(builder, mock(ConversationEventStore.class));

        assertThrows(IllegalStateException.class, () -> node.apply(state));
    }

    @Test
    void rejectsCircularTaskDependencies() {
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        ChatClient client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        OverAllState state = mock(OverAllState.class);
        when(builder.build()).thenReturn(client);
        when(client.prompt().user(anyString()).call().chatResponse()).thenReturn(of("""
                {
                  "goal": "goal",
                  "tasks": [
                    {"id":"T1","question":"q1","source":"WEB","dependsOn":["T2"],"successCriteria":"c1"},
                    {"id":"T2","question":"q2","source":"WEB","dependsOn":["T1"],"successCriteria":"c2"}
                  ]
                }
                """));
        when(state.value("route", "")).thenReturn("WEB");
        when(state.value("research_mode", "")).thenReturn("DEEP");
        when(state.value("input", "")).thenReturn("复杂问题");
        when(state.value("search_query", "")).thenReturn("研究问题");

        ResearchPlanNode node = new ResearchPlanNode(builder, mock(ConversationEventStore.class));

        assertThrows(IllegalStateException.class, () -> node.apply(state));
    }

    @Test
    void rejectsBothRouteWhenPlanOnlyUsesWebSources() {
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        ChatClient client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        OverAllState state = mock(OverAllState.class);
        when(builder.build()).thenReturn(client);
        when(client.prompt().user(anyString()).call().chatResponse()).thenReturn(of("""
                {
                  "goal": "研究方案",
                  "tasks": [
                    {"id":"T1","question":"网页问题一","source":"WEB","dependsOn":[],"successCriteria":"c1"},
                    {"id":"T2","question":"网页问题二","source":"WEB","dependsOn":[],"successCriteria":"c2"}
                  ]
                }
                """));
        when(state.value("route", "")).thenReturn("BOTH");
        when(state.value("research_mode", "")).thenReturn("DEEP");
        when(state.value("input", "")).thenReturn("复杂问题");
        when(state.value("search_query", "")).thenReturn("研究问题");

        ResearchPlanNode node = new ResearchPlanNode(builder, mock(ConversationEventStore.class));

        assertThrows(IllegalStateException.class, () -> node.apply(state));
    }

    @Test
    void acceptsBothSourceAsCoverageForBothRoute() {
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        ChatClient client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        OverAllState state = mock(OverAllState.class);
        when(builder.build()).thenReturn(client);
        when(client.prompt().user(anyString()).call().chatResponse()).thenReturn(of("""
                {
                  "goal": "研究方案",
                  "tasks": [
                    {"id":"T1","question":"本地与网页问题","source":"BOTH","dependsOn":[],"successCriteria":"c1"},
                    {"id":"T2","question":"补充问题","source":"WEB","dependsOn":[],"successCriteria":"c2"}
                  ]
                }
                """));
        when(state.value("route", "")).thenReturn("BOTH");
        when(state.value("research_mode", "")).thenReturn("DEEP");
        when(state.value("input", "")).thenReturn("复杂问题");
        when(state.value("search_query", "")).thenReturn("研究问题");

        var updates = new ResearchPlanNode(builder, mock(ConversationEventStore.class)).apply(state);

        assertEquals("READY", updates.get("research_plan_status"));
    }
}
