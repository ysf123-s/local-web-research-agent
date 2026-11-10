package com.dataresearch.agent.Node;

import com.alibaba.cloud.ai.graph.OverAllState;
import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.context.ModelInputBudget;
import com.dataresearch.agent.service.AiSearchService;
import com.dataresearch.agent.service.HybridRetrievalService;
import com.dataresearch.agent.service.WebPageFetcher;
import com.dataresearch.agent.service.WebSourceCheckService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;

import java.util.HashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.dataresearch.agent.support.ChatResponses.of;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/** 受控注入模型误判，验证代码对空资料和未展示来源的最低保护，不代替语义质量评测。 */
class EvidenceGateInputGuardTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final ChatClient.Builder builder = mock(ChatClient.Builder.class);
    private final ChatClient client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
    private final ConversationEventStore events = mock(ConversationEventStore.class);
    private final WebSourceCheckService checks = new WebSourceCheckService(mock(WebPageFetcher.class));

    @Test
    void emptyLocalEvidenceCannotPassAModelSufficientDecision() {
        sufficient();
        var result = gate(ModelInputBudget.standalone()).apply(state("LOCAL_DATA", List.of(), List.of()));
        assertEquals("INSUFFICIENT", result.get("evidence_status"));
    }

    @Test
    void titleAndMetadataWithoutLocalBodyCannotPass() {
        sufficient();
        var hit = local("", "");
        var result = gate(ModelInputBudget.standalone()).apply(state("LOCAL_DATA", List.of(hit), List.of()));
        assertEquals("INSUFFICIENT", result.get("evidence_status"));
    }

    @Test
    void evidenceRemovedFromTheActualModelInputCannotEstablishSufficiency() {
        sufficient();
        var hidden = oversizedIdentity();
        var result = gate(new ModelInputBudget(7000, 7000, 0, 0))
                .apply(state("WEB", List.of(), List.of(hidden)));
        String sent = capturedInput();
        assertFalse(sent.contains(hidden.url()));
        assertFalse(sent.contains(hidden.evidenceId()));
        assertTrue(sent.contains("部分证据未展示"));
        assertEquals("INSUFFICIENT", result.get("evidence_status"));
    }

    @Test
    void sourceReadCannotChooseAUrlHiddenByInputBudget() throws Exception {
        var hidden = oversizedIdentity();
        reply(mapper.writeValueAsString(Map.of("status", "INSUFFICIENT", "reason", "缺少原文日期",
                "followUpQuery", "", "sourceUrlsToCheck", List.of(hidden.url()))));
        var result = gate(new ModelInputBudget(7000, 7000, 0, 0))
                .apply(state("WEB", List.of(), List.of(hidden)));
        assertFalse(capturedInput().contains(hidden.url()));
        assertTrue(((List<?>) result.get("source_check_urls")).isEmpty(), "不能选择预算隐藏的 URL");
        assertEquals("FINAL", result.get("evidence_next"));
    }

    @Test
    void readableParentTextCanPassWhenChildTextIsEmpty() {
        sufficient();
        var result = gate(ModelInputBudget.standalone())
                .apply(state("LOCAL_DATA", List.of(local("", "本次实际支出42.50元。")), List.of()));
        assertEquals("SUFFICIENT", result.get("evidence_status"));
    }

    @Test
    void bothRouteKeepsItsExistingWebEvidenceRequirement() {
        sufficient();
        var result = gate(ModelInputBudget.standalone())
                .apply(state("BOTH", List.of(local("本次实际支出42.50元。", "")), List.of()));
        assertEquals("INSUFFICIENT", result.get("evidence_status"));
    }

    @Test
    void deepModeCannotPassWhenOnlyTaskDescriptionsRemain() {
        sufficient();
        var empty = state("LOCAL_DATA", List.of(), List.of());
        empty.updateState(Map.of("research_mode", "DEEP"));
        var result = gate(ModelInputBudget.standalone()).apply(empty);
        assertEquals("INSUFFICIENT", result.get("evidence_status"));
    }

    @Test
    void omittedTailCandidateCannotBeReadWhileVisibleCandidatesRemainAvailable() throws Exception {
        List<AiSearchService.WebSource> sources = new ArrayList<>();
        for (int i = 0; i < 40; i++) sources.add(new AiSearchService.WebSource("来源" + i,
                "https://example.org/" + "source-path-".repeat(40) + i, "发布日期为2026-10-08。", "2026-10-08"));
        var first = sources.get(0);
        var hidden = sources.get(sources.size() - 1);
        reply(mapper.writeValueAsString(Map.of("status", "INSUFFICIENT", "reason", "缺少原文日期",
                "followUpQuery", "", "sourceUrlsToCheck", List.of(first.url(), hidden.url()))));
        var result = gate(new ModelInputBudget(7000, 7000, 0, 0)).apply(state("WEB", List.of(), sources));
        String sent = capturedInput();
        assertTrue(sent.contains(first.url()));
        assertFalse(sent.contains(hidden.url()));
        assertTrue(((List<?>) result.get("source_check_urls")).equals(List.of(first.url())),
                "只应接受仍在模型输入中的候选");
    }

    @Test
    void visibleUrlOnlyCandidateCanStillBeSelectedForReading() throws Exception {
        var source = new AiSearchService.WebSource("官方发布日期", "https://example.org/date", "", "");
        reply(mapper.writeValueAsString(Map.of("status", "INSUFFICIENT", "reason", "尚未读取发布日期",
                "followUpQuery", "", "sourceUrlsToCheck", List.of(source.url()))));
        var result = gate(ModelInputBudget.standalone()).apply(state("WEB", List.of(), List.of(source)));
        assertEquals("CHECK_SOURCES", result.get("evidence_next"));
        assertEquals(List.of(source.url()), result.get("source_check_urls"));
    }

    private void sufficient() {
        reply("""
                {"status":"SUFFICIENT","reason":"模型宣称已有充分证据","followUpQuery":"",
                 "sourceUrlsToCheck":[]}
                """);
    }

    private void reply(String output) {
        when(builder.build()).thenReturn(client);
        when(client.prompt().user(anyString()).call().chatResponse()).thenReturn(of(output));
        clearInvocations(client.prompt());
    }

    private String capturedInput() {
        var sent = ArgumentCaptor.forClass(String.class);
        verify(client.prompt()).user(sent.capture());
        return sent.getValue();
    }

    private EvidenceGateNode gate(ModelInputBudget budget) {
        return new EvidenceGateNode(builder, mapper, 2, checks, events, budget);
    }

    private OverAllState state(String route, List<?> local, List<?> web) {
        Map<String, Object> data = new HashMap<>();
        data.put("input", "本次实际花费和发布日期是什么？");
        data.put("route", route);
        data.put("thread_id", "guard-fixture");
        data.put("turn_id", "turn");
        data.put("web_attempts", 2);
        data.put("retrieval_hits", local);
        data.put("web_evidence", web);
        return new OverAllState(data);
    }

    private HybridRetrievalService.RetrievalHit local(String child, String parent) {
        return new HybridRetrievalService.RetrievalHit("L-guard", child, "P-guard", "本地账单", parent,
                Map.of("source", "local-fixture"), 1.0, List.of("KEYWORD"));
    }

    private AiSearchService.WebSource oversizedIdentity() {
        // URL 属于不可截断的来源身份信息；迫使输入预算移除整条来源，不做真实网络请求。
        return new AiSearchService.WebSource("官方发布日期", "https://example.org/" + "source-segment-".repeat(6000),
                "发布日期为2026-10-08，实际花费42.50元。", "2026-10-08");
    }
}
