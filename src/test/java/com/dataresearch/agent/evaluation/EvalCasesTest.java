package com.dataresearch.agent.evaluation;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EvalCasesTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void shippedCaseSetMatchesItsFrozenManifestAndCoversEveryRoute() {
        EvalCases.Loaded loaded = EvalCases.load(EvalCases.DEFAULT_LOCATION, mapper, false);

        EvalCaseSet set = loaded.set();
        assertEquals(20, set.cases().size());
        assertEquals("2026-11-21", set.annotatedOn());
        Set<String> routes = set.cases().stream().flatMap(item -> item.acceptableRoutes().stream())
                .collect(Collectors.toSet());
        assertEquals(Set.of("DIRECT", "LOCAL_DATA", "WEB", "BOTH"), routes);
        assertTrue(set.cases().stream().anyMatch(EvalCaseSet.EvalCase::expectsAbstention));
        assertTrue(set.cases().stream().anyMatch(item -> item.tags().contains("false-premise")));
        assertEquals(3, loaded.corpus().size());
        assertTrue(loaded.corpus().keySet().stream().allMatch(id -> id.startsWith("eval-")));
        assertTrue(loaded.corpus().values().stream().noneMatch(text -> text.contains("\r")));
        assertEquals(64, loaded.fingerprint().length());
    }

    @Test
    void badCaseKeepsTheExactSmokeTestQuestion() {
        EvalCaseSet.EvalCase bad = EvalCases.load(EvalCases.DEFAULT_LOCATION, mapper, false).set().cases().stream()
                .filter(item -> item.id().equals("bad-latest-version-acceptance")).findFirst().orElseThrow();

        assertEquals("分别查一下 pgvector 和 Milvus 当前最新稳定版本的版本号和发布日期，并对比两者支持的向量索引类型",
                bad.question());
        assertTrue(bad.tags().contains("bad-case"));
        assertEquals(6, bad.requiredFacts().size());
    }

    @Test
    void editedQuestionsAreRejectedUntilRefrozen(@TempDir Path dir) throws IOException {
        copyShippedSet(dir);
        Path cases = dir.resolve("cases.json");
        Files.writeString(cases, Files.readString(cases, StandardCharsets.UTF_8).replace("7 天", "10 天"),
                StandardCharsets.UTF_8);
        String location = location(dir);

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> EvalCases.load(location, mapper, false));
        assertTrue(failure.getMessage().contains("cases.json"));
        assertEquals(20, EvalCases.load(location, mapper, true).set().cases().size());
    }

    @Test
    void lineEndingsAndBomDoNotChangeTheFrozenHash(@TempDir Path dir) throws IOException {
        copyShippedSet(dir);
        for (String name : List.of("cases.json", "corpus/novaqueue-ops-manual.md")) {
            Path file = dir.resolve(name);
            String text = Files.readString(file, StandardCharsets.UTF_8);
            Files.writeString(file, "\uFEFF" + text.replace("\n", "\r\n"), StandardCharsets.UTF_8);
        }

        EvalCases.Loaded copy = EvalCases.load(location(dir), mapper, false);

        assertEquals(EvalCases.load(EvalCases.DEFAULT_LOCATION, mapper, false).fingerprint(), copy.fingerprint());
        assertFalse(copy.corpus().get("eval-novaqueue-ops-manual").contains("\r"));
    }

    @Test
    void validationListsEveryProblemAtOnce() {
        var noFacts = new EvalCaseSet.EvalCase("a", "web", "问题", List.of("WEB"), "", List.of(), List.of(), false,
                List.of(), List.of(), "");
        var badRoute = new EvalCaseSet.EvalCase("a", "web", "问题", List.of("INTERNET"), "FAST",
                List.of(new EvalCaseSet.Fact("F1", "事实"), new EvalCaseSet.Fact("F1", "重复")), List.of(), false,
                List.of(), List.of(), "");
        var set = new EvalCaseSet(1, "2026-11-21", "", List.of(new EvalCaseSet.CorpusDoc("notes", "notes.md")),
                List.of(noFacts, badRoute));

        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class, () -> EvalCases.validate(set));

        String message = failure.getMessage();
        assertTrue(message.contains("eval-"), message);
        assertTrue(message.contains("没有必要事实"), message);
        assertTrue(message.contains("题目编号重复"), message);
        assertTrue(message.contains("未知路线 INTERNET"), message);
        assertTrue(message.contains("未知模式 FAST"), message);
        assertTrue(message.contains("事实编号为空或重复"), message);
    }

    private void copyShippedSet(Path dir) throws IOException {
        Files.createDirectories(dir.resolve("corpus"));
        for (String name : List.of("cases.json", "manifest.json", "corpus/novaqueue-ops-manual.md",
                "corpus/incident-20260914.md", "corpus/architecture-review-20261012.md")) {
            try (var input = new ClassPathResource("evaluation/agent/" + name).getInputStream()) {
                Files.write(dir.resolve(name), input.readAllBytes());
            }
        }
    }

    private String location(Path dir) {
        return dir.toUri().toString().replaceAll("/$", "");
    }
}
