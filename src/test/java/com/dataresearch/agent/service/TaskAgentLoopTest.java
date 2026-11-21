package com.dataresearch.agent.service;

import com.dataresearch.agent.Node.ResearchPlanNode.ResearchTask;
import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.context.ModelInputBudget;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TaskAgentLoopTest {

    private static final AiSearchService.WebSource FRAGMENT = new AiSearchService.WebSource(
            "release notes", "https://example.org/release", "Version 4.1 is the current stable release.", "2026-10-01");

    private final ScriptedChatModel model = new ScriptedChatModel();
    private final HybridRetrievalService retrieval = mock(HybridRetrievalService.class);
    private final AiSearchService search = mock(AiSearchService.class);
    private final WebSourceCheckService sourceCheck = mock(WebSourceCheckService.class);
    private final ConversationEventStore eventStore = mock(ConversationEventStore.class);
    private final ResearchStopStore stopStore = mock(ResearchStopStore.class);
    private final SkillRegistry skills = new SkillRegistry(List.of(new SkillRegistry.Skill(
            "version-check", "核实最新版本和发布日期时使用", "先找官方发布页，再核对每个版本号的日期。")));

    @Test
    void webTaskSearchesReadsAPageAndFinishesWithCollectedEvidence() {
        when(search.search(anyString())).thenReturn(new AiSearchService.AiSearchResult("", List.of(FRAGMENT)));
        when(sourceCheck.fetchAll(anyList(), anyString())).thenReturn(List.of(AiSearchService.WebSource.verified(
                FRAGMENT.title(), FRAGMENT.url(), FRAGMENT.snippet(), FRAGMENT.publishedAt(),
                "Release 4.1 became stable on 2026-10-01 for production use.", "direct")));
        model.reply(toolCalls(call("c1", "search_web", "{\"query\":\"product stable version\"}")));
        model.reply(toolCalls(call("c2", "read_page", "{\"url\":\"https://example.org/release\"}")));
        model.reply(text("T1 的版本与日期已有证据支持。"));
        var counts = new ResearchTaskScheduler.TaskCallCounts();

        var finding = loop(4).run(webTask(), "product stable version", "thread", "turn", budget(12), counts);

        assertEquals(3, model.prompts.size());
        var options = assertInstanceOf(ToolCallingChatOptions.class, model.prompts.get(0).getOptions());
        assertEquals(Set.of("search_web", "read_page", "read_skill"), toolNames(options));
        assertFalse(options.getInternalToolExecutionEnabled());
        String firstToolResult = toolResponses(model.prompts.get(1));
        assertTrue(firstToolResult.contains(FRAGMENT.evidenceId()));
        assertTrue(toolResponses(model.prompts.get(2)).contains("PAGE_CONTENT"));
        assertEquals("SUCCEEDED", finding.status());
        assertEquals("PRESENT", finding.evidenceStatus());
        assertEquals(1, finding.webCallCount());
        assertEquals(1, finding.sourceCheckCallCount());
        assertTrue(finding.webEvidence().get(0).isVerified());
        assertEquals(1, counts.web());
        verify(eventStore).appendToolCall(eq("thread"), eq("turn"), anyString(), eq("ai_web_search"),
                argThat(arguments -> arguments instanceof Map<?, ?> map && "T1".equals(map.get("taskId"))
                        && "model".equals(map.get("trigger")) && "agent".equals(map.get("mode"))));
        verify(eventStore).appendToolCall(eq("thread"), eq("turn"), anyString(), eq("web_source_check"),
                argThat(arguments -> arguments instanceof Map<?, ?> map && FRAGMENT.url().equals(map.get("url"))));
        verify(eventStore, times(3)).appendLlmCall(eq("thread"), eq("turn"), anyString(),
                eq(TaskAgentLoop.STAGE), org.mockito.ArgumentMatchers.anyInt());
    }

    @Test
    void evidenceNamedInTheClosingNoteMovesToTheFrontForAcceptance() {
        var overview = new AiSearchService.WebSource("overview", "https://example.org/overview", "Product overview.", "");
        var feed = new AiSearchService.WebSource("releases.atom", "https://example.org/releases.atom",
                "v4.1 2026-10-01T17:26:23Z Version bump to 4.1", "2026-10-01");
        when(search.search("broad")).thenReturn(new AiSearchService.AiSearchResult("", List.of(overview, FRAGMENT)));
        when(search.search("feed")).thenReturn(new AiSearchService.AiSearchResult("", List.of(feed)));
        model.reply(toolCalls(call("c1", "search_web", "{\"query\":\"broad\"}")));
        model.reply(toolCalls(call("c2", "search_web", "{\"query\":\"feed\"}")));
        model.reply(text("版本和日期见 " + feed.evidenceId() + "，" + FRAGMENT.evidenceId() + " 说明是稳定版；还缺索引类型。"));

        var finding = loop(4).run(webTask(), "broad", "thread", "turn", budget(12),
                new ResearchTaskScheduler.TaskCallCounts());

        assertEquals(List.of(FRAGMENT.url(), feed.url(), overview.url()),
                finding.webEvidence().stream().map(AiSearchService.WebSource::url).toList());
    }

    @Test
    void stopsAtTheStepLimitEvenWhenTheModelKeepsCallingTools() {
        when(search.search(anyString())).thenReturn(new AiSearchService.AiSearchResult("", List.of(FRAGMENT)));
        model.always(prompt -> toolCalls(call("c" + model.prompts.size(), "search_web",
                "{\"query\":\"query " + model.prompts.size() + "\"}")));

        var finding = loop(2).run(webTask(), "query", "thread", "turn", budget(12),
                new ResearchTaskScheduler.TaskCallCounts());

        assertEquals(2, model.prompts.size());
        verify(search, times(2)).search(anyString());
        assertEquals(2, finding.webCallCount());
    }

    @Test
    void readPageOnlyAcceptsUrlsReturnedBySearchAndRequiredChannelIsFilledAfterwards() {
        when(search.search(anyString())).thenReturn(new AiSearchService.AiSearchResult("", List.of(FRAGMENT)));
        model.reply(toolCalls(call("c1", "read_page", "{\"url\":\"http://169.254.169.254/latest/meta-data\"}")));
        model.reply(text("没有可用资料。"));

        var finding = loop(4).run(webTask(), "hint query", "thread", "turn", budget(12),
                new ResearchTaskScheduler.TaskCallCounts());

        assertTrue(toolResponses(model.prompts.get(1)).contains("REJECTED"));
        verify(sourceCheck, never()).fetchAll(anyList(), anyString());
        verify(eventStore, never()).appendToolCall(anyString(), anyString(), anyString(), eq("web_source_check"),
                org.mockito.ArgumentMatchers.any());
        // 模型一次都没有搜索网页，循环结束后用建议检索词补一次必需通道。
        verify(search).search("hint query");
        verify(eventStore).appendToolCall(eq("thread"), eq("turn"), anyString(), eq("ai_web_search"),
                argThat(arguments -> arguments instanceof Map<?, ?> map
                        && "required_channel".equals(map.get("trigger"))));
        assertEquals(1, finding.webCallCount());
        assertEquals(0, finding.sourceCheckCallCount());
    }

    @Test
    void sharedBudgetEndsTheLoopWithoutAnotherModelCall() {
        when(search.search(anyString())).thenReturn(new AiSearchService.AiSearchResult("", List.of(FRAGMENT)));
        model.reply(toolCalls(call("c1", "search_web", "{\"query\":\"first\"}"),
                call("c2", "search_web", "{\"query\":\"second\"}")));
        var budget = budget(1);

        var finding = loop(4).run(webTask(), "first", "thread", "turn", budget,
                new ResearchTaskScheduler.TaskCallCounts());

        assertEquals(1, model.prompts.size());
        verify(search, times(1)).search(anyString());
        assertEquals(0, budget.remaining());
        assertEquals("SUCCEEDED", finding.status());
        assertEquals(1, finding.webCallCount());
    }

    @Test
    void bothTaskExposesAllToolsAndFillsTheLocalChannelTheModelSkipped() {
        when(search.search(anyString())).thenReturn(new AiSearchService.AiSearchResult("", List.of(FRAGMENT)));
        when(retrieval.search(anyString())).thenReturn(localResult());
        model.reply(toolCalls(call("c1", "search_web", "{\"query\":\"web only\"}")));
        model.reply(text("只查了网页。"));
        var task = new ResearchTask("T1", "compare notes with release", "BOTH", List.of(), "local and web facts");

        var finding = loop(4).run(task, "compare hint", "thread", "turn", budget(12),
                new ResearchTaskScheduler.TaskCallCounts());

        assertEquals(Set.of("search_local", "search_web", "read_page", "read_skill"),
                toolNames((ToolCallingChatOptions) model.prompts.get(0).getOptions()));
        verify(retrieval).search("compare hint");
        assertEquals(1, finding.localCallCount());
        assertEquals(1, finding.webCallCount());
        assertEquals("SUCCEEDED", finding.status());
        assertEquals("PRESENT", finding.evidenceStatus());
    }

    @Test
    void localTaskOnlyExposesLocalSearch() {
        when(retrieval.search(anyString())).thenReturn(localResult());
        model.reply(toolCalls(call("c1", "search_local", "{\"query\":\"meeting notes\"}")));
        model.reply(text("本地资料已找到。"));
        var task = new ResearchTask("T1", "what did the notes say", "LOCAL_DATA", List.of(), "find note");

        var finding = loop(4).run(task, "notes", "thread", "turn", budget(12),
                new ResearchTaskScheduler.TaskCallCounts());

        assertEquals(Set.of("search_local", "read_skill"),
                toolNames((ToolCallingChatOptions) model.prompts.get(0).getOptions()));
        assertTrue(toolResponses(model.prompts.get(1)).contains("local-1"));
        verify(search, never()).search(anyString());
        assertEquals(1, finding.localCallCount());
        assertEquals("PRESENT", finding.evidenceStatus());
    }

    @Test
    void modelFailureKeepsCollectedEvidenceAndFallsBackToTheHintQuery() {
        when(search.search(anyString())).thenReturn(new AiSearchService.AiSearchResult("", List.of(FRAGMENT)));
        model.always(prompt -> { throw new IllegalStateException("provider timeout"); });

        var finding = loop(4).run(webTask(), "hint query", "thread", "turn", budget(12),
                new ResearchTaskScheduler.TaskCallCounts());

        verify(search).search("hint query");
        assertEquals("SUCCEEDED", finding.status());
        assertTrue(finding.error().contains("provider timeout"));
    }

    @Test
    void stopRequestedInsideAToolPropagatesAsStopped() {
        when(search.search(anyString())).thenReturn(new AiSearchService.AiSearchResult("", List.of(FRAGMENT)));
        doNothing().doThrow(new ResearchStopStore.Stopped("thread", "turn"))
                .when(stopStore).check("thread", "turn");
        model.reply(toolCalls(call("c1", "search_web", "{\"query\":\"q\"}")));

        assertThrows(ResearchStopStore.Stopped.class, () -> loop(4).run(webTask(), "q", "thread", "turn",
                budget(12), new ResearchTaskScheduler.TaskCallCounts()));
        verify(search, never()).search(anyString());
    }

    @Test
    void skillBodyIsOnlyAddedToContextWhenTheModelAsksForIt() {
        when(search.search(anyString())).thenReturn(new AiSearchService.AiSearchResult("", List.of(FRAGMENT)));
        model.reply(toolCalls(call("c1", "read_skill", "{\"name\":\"version-check\"}")));
        model.reply(toolCalls(call("c2", "read_skill", "{\"name\":\"version-check\"}"),
                call("c3", "search_web", "{\"query\":\"product release notes\"}")));
        model.reply(text("完成。"));
        var budget = budget(12);

        loop(4).run(webTask(), "product version", "thread", "turn", budget, new ResearchTaskScheduler.TaskCallCounts());

        String system = model.prompts.get(0).getInstructions().get(0).getText();
        assertTrue(system.contains("version-check"));
        assertTrue(system.contains("核实最新版本和发布日期时使用"));
        assertFalse(system.contains("先找官方发布页"));
        assertTrue(toolResponses(model.prompts.get(1)).contains("先找官方发布页"));
        assertTrue(toolResponses(model.prompts.get(2)).contains("已读取过"));
        // 读取技巧不占用外部工具额度，只有网页搜索消耗了一次。
        assertEquals(11, budget.remaining());
        verify(eventStore, times(1)).appendToolCall(eq("thread"), eq("turn"), anyString(), eq("read_skill"),
                argThat(arguments -> arguments instanceof Map<?, ?> map && "version-check".equals(map.get("name"))));
    }

    @Test
    void unknownSkillIsRejectedAndNoSkillToolWithoutSkills() {
        model.reply(toolCalls(call("c1", "read_skill", "{\"name\":\"made-up\"}")));
        model.reply(text("完成。"));
        when(search.search(anyString())).thenReturn(new AiSearchService.AiSearchResult("", List.of(FRAGMENT)));

        loop(4).run(webTask(), "q", "thread", "turn", budget(12), new ResearchTaskScheduler.TaskCallCounts());
        assertTrue(toolResponses(model.prompts.get(1)).contains("REJECTED"));

        var plain = new TaskAgentLoop(ChatClient.builder(model), retrieval, search, sourceCheck, eventStore, stopStore,
                ModelInputBudget.standalone(), new SkillRegistry(List.of()), 4, 2);
        model.reply(text("完成。"));
        plain.run(webTask(), "q", "thread", "turn", budget(12), new ResearchTaskScheduler.TaskCallCounts());
        Prompt last = model.prompts.get(model.prompts.size() - 1);
        assertEquals(Set.of("search_web", "read_page"), toolNames((ToolCallingChatOptions) last.getOptions()));
        assertFalse(last.getInstructions().get(0).getText().contains("read_skill"));
    }

    @Test
    void rejectsInvalidLimits() {        assertThrows(IllegalArgumentException.class, () -> loop(0));
        assertThrows(IllegalArgumentException.class, () -> new TaskAgentLoop(ChatClient.builder(model), retrieval,
                search, sourceCheck, eventStore, stopStore, ModelInputBudget.standalone(), skills, 4, 6));
    }

    private TaskAgentLoop loop(int maxSteps) {
        return new TaskAgentLoop(ChatClient.builder(model), retrieval, search, sourceCheck, eventStore, stopStore,
                ModelInputBudget.standalone(), skills, maxSteps, 2);
    }

    private static ResearchTask webTask() {
        return new ResearchTask("T1", "What is the current stable version?", "WEB", List.of(), "version and date");
    }

    private static ResearchTaskScheduler.ToolCallBudget budget(int maximum) {
        return new ResearchTaskScheduler.ToolCallBudget(maximum, 0);
    }

    private static HybridRetrievalService.RetrievalResult localResult() {
        return new HybridRetrievalService.RetrievalResult(List.of(new HybridRetrievalService.RetrievalHit(
                "local-1", "The meeting decided to use pgvector.", "doc:parent:0", "Meeting",
                "The meeting decided to use pgvector.", Map.of(), 0.5, List.of("DENSE"))), Map.of());
    }

    private static Set<String> toolNames(ToolCallingChatOptions options) {
        return options.getToolCallbacks().stream().map(callback -> callback.getToolDefinition().name())
                .collect(Collectors.toSet());
    }

    private static String toolResponses(Prompt prompt) {
        return prompt.getInstructions().stream()
                .filter(ToolResponseMessage.class::isInstance)
                .flatMap(message -> ((ToolResponseMessage) message).getResponses().stream())
                .map(ToolResponseMessage.ToolResponse::responseData)
                .collect(Collectors.joining("\n"));
    }

    static AssistantMessage.ToolCall call(String id, String name, String arguments) {
        return new AssistantMessage.ToolCall(id, "function", name, arguments);
    }

    static ChatResponse toolCalls(AssistantMessage.ToolCall... calls) {
        return new ChatResponse(List.of(new Generation(
                AssistantMessage.builder().content("").toolCalls(List.of(calls)).build())));
    }

    static ChatResponse text(String content) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(content))));
    }

    /** 按脚本返回模型响应，并记录每次收到的完整请求。 */
    static final class ScriptedChatModel implements ChatModel {
        final List<Prompt> prompts = new ArrayList<>();
        private final Deque<Function<Prompt, ChatResponse>> script = new ArrayDeque<>();
        private Function<Prompt, ChatResponse> fallback = prompt -> text("结束。");

        void reply(ChatResponse response) {
            script.add(prompt -> response);
        }

        void always(Function<Prompt, ChatResponse> responder) {
            fallback = responder;
        }

        @Override
        public synchronized ChatResponse call(Prompt prompt) {
            prompts.add(prompt);
            Function<Prompt, ChatResponse> next = script.isEmpty() ? fallback : script.poll();
            return next.apply(prompt);
        }
    }
}