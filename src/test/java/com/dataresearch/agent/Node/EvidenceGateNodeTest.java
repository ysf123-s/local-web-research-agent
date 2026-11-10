package com.dataresearch.agent.Node;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.service.AiSearchService;
import com.dataresearch.agent.service.ResearchTaskScheduler;
import com.dataresearch.agent.service.WebPageFetcher;
import com.dataresearch.agent.service.WebSourceCheckService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.dataresearch.agent.support.ChatResponses.of;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doReturn;

class EvidenceGateNodeTest {

    @Test
    void missingFactsOrConflictsStillTriggerOptionalPageRead() {
        for (String status : List.of("INSUFFICIENT", "CONFLICT")) {
            var source = new AiSearchService.WebSource("official", "https://example.org/date",
                    "The release date needs clarification.", "");
            var builder = mock(ChatClient.Builder.class);
            var client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
            when(builder.build()).thenReturn(client);
            when(client.prompt().user(anyString()).call().chatResponse()).thenReturn(of("""
                    {"status":"%s","reason":"Date is missing or disputed.","followUpQuery":"",
                     "sourceUrlsToCheck":["%s"]}
                    """.formatted(status, source.url())));
            var gate = new EvidenceGateNode(builder, new ObjectMapper(), 2,
                    new WebSourceCheckService(mock(WebPageFetcher.class)), mock(ConversationEventStore.class));
            var result = gate.apply(new OverAllState(Map.of("route", "WEB", "web_attempts", 1,
                    "web_query", "release date", "web_evidence", List.of(source))));
            assertEquals(status, result.get("evidence_status"));
            assertEquals("CHECK_SOURCES", result.get("evidence_next"));
            assertEquals(List.of(source.url()), result.get("source_check_urls"));
        }
    }

    @Test
    void generatedAnswerAndUrlOnlyCannotPassEvenIfModelSaysSufficient() {
        var source = new AiSearchService.WebSource("official", "https://example.org/date", "", "");
        var builder = mock(ChatClient.Builder.class);
        var client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        when(builder.build()).thenReturn(client);
        when(client.prompt().user(anyString()).call().chatResponse()).thenReturn(of("""
                {"status":"SUFFICIENT","reason":"Generated answer gives a date.","followUpQuery":"",
                 "sourceUrlsToCheck":[]}
                """));
        var gate = new EvidenceGateNode(builder, new ObjectMapper(), 2,
                new WebSourceCheckService(mock(WebPageFetcher.class)), mock(ConversationEventStore.class));
        var result = gate.apply(new OverAllState(Map.of("route", "WEB", "web_attempts", 1,
                "web_answer", "Generated answer: September 29, 2026.", "web_evidence", List.of(source))));
        assertEquals("INSUFFICIENT", result.get("evidence_status"));
    }

    @Test
    void retriesOnlyOnceForAConcretePublicFollowUp() {
        assertTrue(EvidenceGateNode.shouldRetry("WEB", 1, "原查询", "INSUFFICIENT",
                "缺少发布日期", "官方公告 发布日期"));
        assertTrue(EvidenceGateNode.shouldRetry("BOTH", 1, "原查询", "CONFLICT",
                "两篇网页发布日期冲突", "官方公告 原始发布日期"));
        assertFalse(EvidenceGateNode.shouldRetry("WEB", 2, "原查询", "INSUFFICIENT",
                "缺少发布日期", "官方公告 发布日期"));
        assertFalse(EvidenceGateNode.shouldRetry("LOCAL_DATA", 0, "原查询", "INSUFFICIENT",
                "用户私有文件缺失", "公开网页 用户文件"));
        assertFalse(EvidenceGateNode.shouldRetry("WEB", 1, "原查询", "SUFFICIENT",
                "", "官方公告 发布日期"));
        assertFalse(EvidenceGateNode.shouldRetry("WEB", 1, "原查询", "CONFLICT",
                "两篇网页冲突", "原查询"));
        assertFalse(EvidenceGateNode.shouldRetry("WEB", 1, "原查询", "INSUFFICIENT",
                "", "官方公告 发布日期"));
    }

    @Test
    void routesToFollowUpThenFinalAfterTheSecondSearch() {
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        ChatClient client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        OverAllState state = mock(OverAllState.class);
        when(builder.build()).thenReturn(client);
        when(client.prompt().user(anyString()).call().chatResponse()).thenReturn(of(
                """
                {"status":"INSUFFICIENT","reason":"缺少官方日期","followUpQuery":"官方公告日期"}
                """));
        when(state.value("route", "")).thenReturn("WEB");
        when(state.value("input", "")).thenReturn("事件哪天发生？");
        when(state.value("search_query", "")).thenReturn("原查询");
        when(state.value("web_query", "")).thenReturn("原查询");
        when(state.value("web_attempts", 0)).thenReturn(1, 2);
        when(state.value("retrieval_hits", List.of())).thenReturn(List.of());
        when(state.value("web_answer", "")).thenReturn("候选答案");
        when(state.value("web_evidence", List.of())).thenReturn(List.of());
        when(state.value("web_status", "NOT_USED")).thenReturn("OK");
        when(state.value("web_error", "")).thenReturn("");
        ConversationEventStore eventStore = mock(ConversationEventStore.class);
        EvidenceGateNode gate = new EvidenceGateNode(builder, new ObjectMapper(), 2,
                mock(WebSourceCheckService.class), eventStore);

        Map<String, Object> first = gate.apply(state);
        Map<String, Object> second = gate.apply(state);

        assertEquals("RESEARCH_AGAIN", first.get("evidence_next"));
        assertEquals("官方公告日期", first.get("web_query"));
        assertEquals("FINAL", second.get("evidence_next"));
        assertEquals("INSUFFICIENT", second.get("evidence_status"));
    }

    @Test
    void retriesWhenTheFirstEvidenceDecisionIsInvalid() {
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        ChatClient client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        OverAllState state = mock(OverAllState.class);
        when(builder.build()).thenReturn(client);
        when(client.prompt().user(anyString()).call().chatResponse()).thenReturn(
                of("not valid json"),
                of("""
                {"status":"SUFFICIENT","reason":"网页证据足够","followUpQuery":""}
                """));
        when(state.value("route", "")).thenReturn("WEB");
        when(state.value("input", "")).thenReturn("问题");
        when(state.value("search_query", "")).thenReturn("原查询");
        when(state.value("web_query", "")).thenReturn("原查询");
        when(state.value("web_attempts", 0)).thenReturn(1);
        when(state.value("retrieval_hits", List.of())).thenReturn(List.of());
        when(state.value("research_findings", List.of())).thenReturn(List.of());
        when(state.value("web_answer", "")).thenReturn("候选答案");
        when(state.value("web_evidence", List.of())).thenReturn(List.of(
                com.dataresearch.agent.service.AiSearchService.WebSource.verified(
                        "官网", "https://example.org/date", "候选", "", "官方网页正文包含日期")));
        when(state.value("web_status", "NOT_USED")).thenReturn("OK");
        when(state.value("web_error", "")).thenReturn("");

        ConversationEventStore eventStore = mock(ConversationEventStore.class);
        EvidenceGateNode gate = new EvidenceGateNode(builder, new ObjectMapper(), 2,
                mock(WebSourceCheckService.class), eventStore);

        Map<String, Object> updates = gate.apply(state);

        assertEquals("SUFFICIENT", updates.get("evidence_status"));
        assertEquals("FINAL", updates.get("evidence_next"));
    }

    @Test
    void deepRepairTargetsTheTaskAndStopsAfterOneRoundEvenWhenModelAsksAgain() {
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        ChatClient client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        OverAllState state = mock(OverAllState.class);
        when(builder.build()).thenReturn(client);
        when(client.prompt().user(anyString()).call().chatResponse()).thenReturn(of("""
                {"status":"INSUFFICIENT","reason":"缺少本地日期","followUpQuery":"",
                 "taskRepairs":[{"taskId":"T1","query":"本地合同 签订日期"}]}
                """));
        when(state.value("research_mode", "SIMPLE")).thenReturn("DEEP");
        when(state.value("research_repair_attempts", 0)).thenReturn(0, 1);
        when(state.value("web_attempts", 0)).thenReturn(0);
        when(state.value("route", "")).thenReturn("LOCAL_DATA");
        var finding = new ResearchTaskScheduler.ResearchFinding("T1", "原查询", "LOCAL_DATA", List.of(),
                "找到日期", "SUCCEEDED", "INSUFFICIENT", "日期缺失", List.of(), "", List.of(), "");
        doReturn(List.of(finding)).when(state).value("research_findings", List.of());
        var eventStore = mock(ConversationEventStore.class);
        var gate = new EvidenceGateNode(builder, new ObjectMapper(), 2,
                mock(WebSourceCheckService.class), eventStore);
        var first = gate.apply(state);
        var second = gate.apply(state);
        assertEquals("REPAIR_TASKS", first.get("evidence_next"));
        assertEquals(List.of(new ResearchTaskScheduler.TaskRepair("T1", "本地合同 签订日期")),
                first.get("task_repairs"));
        assertFalse(first.containsKey("web_query"));
        assertEquals("FINAL", second.get("evidence_next"));
        assertEquals(List.of(), second.get("task_repairs"));
    }

    @Test
    void deepModeDoesNotFallBackToUnassignedGlobalWebSearch() {
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        ChatClient client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        OverAllState state = mock(OverAllState.class);
        when(builder.build()).thenReturn(client);
        when(client.prompt().user(anyString()).call().chatResponse()).thenReturn(of("""
                {"status":"INSUFFICIENT","reason":"缺少日期","followUpQuery":"官方日期",
                 "taskRepairs":[{"taskId":"unknown","query":"官方日期"}]}
                """));
        when(state.value("research_mode", "SIMPLE")).thenReturn("DEEP");
        when(state.value("research_repair_attempts", 0)).thenReturn(0);
        when(state.value("web_attempts", 0)).thenReturn(1);
        when(state.value("route", "")).thenReturn("WEB");
        doReturn(List.of()).when(state).value("research_findings", List.of());
        var eventStore = mock(ConversationEventStore.class);
        var result = new EvidenceGateNode(builder, new ObjectMapper(), 2,
                mock(WebSourceCheckService.class), eventStore).apply(state);
        assertEquals("FINAL", result.get("evidence_next"));
        assertEquals(List.of(), result.get("task_repairs"));
    }

    @Test
    void checksAnotherCandidateAfterTheFirstPageDoesNotAnswerTheQuestion() {
        var intro = new AiSearchService.WebSource("介绍页", "https://example.org/intro", "候选", "");
        var release = new AiSearchService.WebSource("发布页", "https://example.org/release", "候选", "");
        var extra = new AiSearchService.WebSource("第三页", "https://example.org/extra", "候选", "");
        var introText = AiSearchService.WebSource.verified(intro.title(), intro.url(), "候选", "",
                "Spring Boot makes it easy to create stand-alone applications.", "jsoup");
        var releaseText = AiSearchService.WebSource.verified(release.title(), release.url(), "候选", "",
                "Spring Boot version 9.9.9 is available in this fictional release.", "jsoup");
        var builder = mock(ChatClient.Builder.class);
        var client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        when(builder.build()).thenReturn(client);
        when(client.prompt().user(anyString()).call().chatResponse()).thenReturn(
                of("""
                        {"status":"INSUFFICIENT","reason":"尚未读取正文","sourceUrlsToCheck":["%s"]}
                        """.formatted(intro.url())),
                of("""
                        {"status":"INSUFFICIENT","reason":"介绍页没有版本号",
                         "sourceUrlsToCheck":["%s","%s","%s"]}
                        """.formatted(intro.url(), release.url(), extra.url())),
                of("""
                        {"status":"SUFFICIENT","reason":"发布页提供版本号",
                         "sourceUrlsToCheck":["%s"]}
                        """.formatted(extra.url())));
        var fetcher = mock(WebPageFetcher.class);
        when(fetcher.fetch(eq(intro), anyString(), anyLong())).thenReturn(introText);
        when(fetcher.fetch(eq(release), anyString(), anyLong())).thenReturn(releaseText);
        var checks = new WebSourceCheckService(fetcher);
        var events = mock(ConversationEventStore.class);
        var mapper = new ObjectMapper();
        var gate = new EvidenceGateNode(builder, mapper, 2, checks, events);
        var checkNode = new WebSourceCheckNode(checks, events, mapper);
        Map<String, Object> values = new HashMap<>(Map.of(
                "route", "WEB", "research_mode", "SIMPLE", "input", "Spring Boot 的版本号是什么？",
                "search_query", "Spring Boot version", "web_query", "Spring Boot version",
                "web_attempts", 1, "tool_call_count", 1,
                "thread_id", "thread", "turn_id", "turn", "web_evidence", List.of(intro, release, extra)));

        var first = gate.apply(new OverAllState(values));
        assertEquals("CHECK_SOURCES", first.get("evidence_next"));
        values.putAll(first);
        values.putAll(checkNode.apply(new OverAllState(values)));
        assertEquals(1, values.get("web_source_check_count"));

        var second = gate.apply(new OverAllState(values));
        assertEquals("CHECK_SOURCES", second.get("evidence_next"));
        assertEquals(List.of(release.url()), second.get("source_check_urls"));
        values.putAll(second);
        values.putAll(checkNode.apply(new OverAllState(values)));
        assertEquals(2, values.get("web_source_check_count"));
        assertEquals(2, values.get("source_check_attempts"));
        assertEquals(3, values.get("tool_call_count"));

        var finalDecision = gate.apply(new OverAllState(values));
        assertEquals("SUFFICIENT", finalDecision.get("evidence_status"));
        assertEquals("FINAL", finalDecision.get("evidence_next"));
        verify(fetcher, times(1)).fetch(eq(intro), anyString(), anyLong());
        verify(fetcher, times(1)).fetch(eq(release), anyString(), anyLong());
        verify(fetcher, org.mockito.Mockito.never()).fetch(eq(extra), anyString(), anyLong());
    }

    @Test
    void canSearchForSuitableCandidatesBeforeCheckingPagesButCannotBypassSearchLimits() {
        var directory = new AiSearchService.WebSource(
                "官方发布目录", "https://example.org/releases", "目录只显示预发布版本", "");
        var builder = mock(ChatClient.Builder.class);
        var client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        when(builder.build()).thenReturn(client);
        when(client.prompt().user(anyString()).call().chatResponse()).thenReturn(of("""
                {"status":"INSUFFICIENT","reason":"缺少正式发布公告",
                 "followUpQuery":"产品 官方 正式发布公告","sourceUrlsToCheck":[]}
                """));
        var gate = new EvidenceGateNode(builder, new ObjectMapper(), 2,
                new WebSourceCheckService(mock(WebPageFetcher.class)), mock(ConversationEventStore.class));

        var initial = new OverAllState(Map.of("route", "WEB", "web_attempts", 1,
                "web_query", "原查询", "web_evidence", List.of(directory)));
        var first = gate.apply(initial);
        assertEquals("RESEARCH_AGAIN", first.get("evidence_next"));
        assertEquals("产品 官方 正式发布公告", first.get("web_query"));
        assertEquals(List.of(), first.get("source_check_urls"));

        for (int[] attempts : List.of(new int[] {2, 0}, new int[] {1, 1})) {
            var state = new OverAllState(Map.of("route", "WEB", "web_attempts", attempts[0],
                    "web_query", "原查询", "source_check_attempts", attempts[1],
                    "web_evidence", List.of(directory)));
            var stopped = gate.apply(state);
            assertEquals("FINAL", stopped.get("evidence_next"));
            assertFalse(stopped.containsKey("web_query"));
        }
    }

    @Test
    void stopsWhenPageOrRoundBudgetIsExhaustedEvenIfModelRequestsMore() {
        var candidate = new AiSearchService.WebSource("候选", "https://example.org/extra", "候选", "");
        var builder = mock(ChatClient.Builder.class);
        var client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        when(builder.build()).thenReturn(client);
        when(client.prompt().user(anyString()).call().chatResponse()).thenReturn(of("""
                {"status":"INSUFFICIENT","reason":"仍缺少版本号","followUpQuery":"新的版本查询",
                 "sourceUrlsToCheck":["%s"]}
                """.formatted(candidate.url())));
        var gate = new EvidenceGateNode(builder, new ObjectMapper(), 2,
                new WebSourceCheckService(mock(WebPageFetcher.class)), mock(ConversationEventStore.class));

        // 覆盖一轮用完两个网页、两轮各用一个网页，以及连续两轮没有网页的情况。
        for (int[] budget : List.of(new int[] {1, 2}, new int[] {2, 2}, new int[] {2, 0})) {
            var state = new OverAllState(Map.of("route", "WEB", "web_attempts", 1,
                    "web_query", "原查询", "source_check_attempts", budget[0],
                    "web_source_check_count", budget[1], "web_evidence", List.of(candidate)));
            var result = gate.apply(state);
            assertEquals("FINAL", result.get("evidence_next"));
            assertEquals(List.of(), result.get("source_check_urls"));
            assertFalse(result.containsKey("web_query"));
        }
    }
}
