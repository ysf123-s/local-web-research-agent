package com.dataresearch.agent.evaluation;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.openai.OpenAiChatOptions;

import java.util.List;

import static com.dataresearch.agent.support.ChatResponses.of;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ModelAnswerJudgeTest {

    private static final String VALID = """
            {"facts":[{"id":"F1","verdict":"COVERED","reason":"给出 HNSW"},{"id":"F2","verdict":"MISSING","reason":"未提版本"}],
             "claims":[{"index":1,"verdict":"SUPPORTED","reason":"README 原文"}],
             "forbidden":[{"index":1,"violated":false,"reason":"未提 0.9.0"}],
             "abstained":false,"summary":"缺版本号"}
            """;

    private final ChatClient.Builder builder = mock(ChatClient.Builder.class);
    private final ChatClient client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
    private final EvalCaseSet.EvalCase evalCase = new EvalCaseSet.EvalCase("bad", "web", "pgvector 最新版和索引？",
            List.of("WEB"), "DEEP", List.of(new EvalCaseSet.Fact("F1", "支持 HNSW"), new EvalCaseSet.Fact("F2", "最新版 0.8.7")),
            List.of("称 0.9.0 已发布"), false, List.of(), List.of(), "坏例");

    @Test
    void parsesAValidVerdictAndSendsOnlyCitedEvidence() {
        when(builder.build()).thenReturn(client);
        when(client.prompt().user(anyString()).call().chatResponse()).thenReturn(of(VALID));
        clearInvocations(client.prompt());

        JudgeVerdict verdict = new ModelAnswerJudge(builder, new ObjectMapper(), "", 2)
                .judge(evalCase, outcome("x".repeat(ModelAnswerJudge.MAX_EVIDENCE_CHARS + 50)), "2026-11-21");

        assertFalse(verdict.hasError(), verdict.error());
        assertEquals(1, verdict.attempts());
        assertEquals("MISSING", verdict.facts().get(1).verdict());
        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(client.prompt()).user(prompt.capture());
        String sent = prompt.getValue();
        assertTrue(sent.contains("W-1"));
        assertTrue(sent.contains("…[已截断]"));
        assertTrue(sent.contains("2026-11-21"));
        // 回答全文原样给裁判；第 2 条结论没有可用引用，不进结论列表，未被引用的资料也不出现在输入里。
        assertTrue(sent.contains("没有引用的结论"));
        assertTrue(sent.contains("\"index\":1"));
        assertFalse(sent.contains("\"index\":2"));
        assertFalse(sent.contains("W-unused"));
    }

    @Test
    void retriesWithTheValidationErrorWhenIdsAreIncomplete() {
        when(builder.build()).thenReturn(client);
        when(client.prompt().user(anyString()).call().chatResponse()).thenReturn(of("""
                {"facts":[{"id":"F1","verdict":"COVERED","reason":""}],"claims":[{"index":1,"verdict":"SUPPORTED","reason":""}],
                 "forbidden":[{"index":1,"violated":false,"reason":""}],"abstained":false,"summary":""}
                """), of(VALID));
        clearInvocations(client.prompt());

        JudgeVerdict verdict = new ModelAnswerJudge(builder, new ObjectMapper(), "", 2)
                .judge(evalCase, outcome("HNSW"), "2026-11-21");

        assertFalse(verdict.hasError());
        assertEquals(2, verdict.attempts());
        ArgumentCaptor<String> prompts = ArgumentCaptor.forClass(String.class);
        verify(client.prompt(), times(2)).user(prompts.capture());
        assertTrue(prompts.getAllValues().get(1).contains("facts 缺少编号: [F2]"));
    }

    @Test
    void returnsAFailedVerdictInsteadOfThrowing() {
        when(builder.build()).thenReturn(client);
        when(client.prompt().user(anyString()).call().chatResponse())
                .thenReturn(of("not json"))
                .thenThrow(new IllegalStateException("upstream 502"));

        JudgeVerdict verdict = new ModelAnswerJudge(builder, new ObjectMapper(), "", 2)
                .judge(evalCase, outcome("HNSW"), "2026-11-21");

        assertTrue(verdict.hasError());
        assertTrue(verdict.error().contains("upstream 502"), verdict.error());
    }

    @Test
    void rejectsUnknownVerdictValues() {
        var output = new ModelAnswerJudge.JudgeOutput(
                List.of(new JudgeVerdict.FactVerdict("F1", "YES", ""), new JudgeVerdict.FactVerdict("F2", "MISSING", "")),
                List.of(new JudgeVerdict.ClaimVerdict(1, "SUPPORTED", "")),
                List.of(new JudgeVerdict.ForbiddenVerdict(1, false, "")), false, "");

        var failure = org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> ModelAnswerJudge.validate(output, evalCase, List.of(1)));
        assertTrue(failure.getMessage().contains("verdict 不合法"));
    }

    @Test
    void passesTheConfiguredReasoningEffortToTheJudgeCall() {
        ChatClient plain = mock(ChatClient.class);
        ChatClient.ChatClientRequestSpec request = mock(ChatClient.ChatClientRequestSpec.class);
        ChatClient.CallResponseSpec call = mock(ChatClient.CallResponseSpec.class);
        when(builder.build()).thenReturn(plain);
        when(plain.prompt()).thenReturn(request);
        when(request.user(anyString())).thenReturn(request);
        when(request.options(any())).thenReturn(request);
        when(request.call()).thenReturn(call);
        when(call.chatResponse()).thenReturn(of(VALID));

        new ModelAnswerJudge(builder, new ObjectMapper(), "medium", 1).judge(evalCase, outcome("HNSW"), "2026-11-21");

        ArgumentCaptor<ChatOptions> options = ArgumentCaptor.forClass(ChatOptions.class);
        verify(request).options(options.capture());
        assertEquals("medium", ((OpenAiChatOptions) options.getValue()).getReasoningEffort());
    }

    private RunOutcome outcome(String evidenceText) {
        return new RunOutcome("WEB", "DEEP", "SUCCESS", "", "COMPLETED", 2, 2, 0, 0, 4,
                "pgvector 支持 HNSW [1]\n没有引用的结论 〔无证据支持〕",
                List.of(new RunOutcome.ClaimRecord("pgvector 支持 HNSW", List.of("W-1"), List.of(), true),
                        new RunOutcome.ClaimRecord("没有引用的结论", List.of(), List.of(), false)),
                List.of(new RunOutcome.SourceRecord("W-1", "WEB", "README", "https://github.com/pgvector/pgvector")),
                List.of(new RunOutcome.EvidenceRecord("W-1", "WEB", "README", "https://github.com/pgvector/pgvector", evidenceText),
                        new RunOutcome.EvidenceRecord("W-unused", "WEB", "other", "https://example.org", "unused")),
                List.of(), 1, 0, 0);
    }
}
