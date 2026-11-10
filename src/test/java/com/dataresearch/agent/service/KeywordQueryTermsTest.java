package com.dataresearch.agent.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KeywordQueryTermsTest {
    @Test
    void chineseQuestionKeepsSearchableContentWithoutQuestionWords() {
        var terms = KeywordQueryTerms.extract("请问正文抓取超时上限是多少秒？");

        assertTrue(terms.containsAll(List.of("正文", "抓取", "超时", "上限")), terms.toString());
        assertFalse(terms.contains("多少"), terms.toString());
        assertFalse(terms.contains("请问"), terms.toString());
    }

    @Test
    void separatelyEnteredChineseKeywordsAreRetained() {
        assertEquals(List.of("故障", "上报", "王强"), KeywordQueryTerms.extract("故障 上报 王强"));
    }

    @Test
    void mixedQueryKeepsNamesDecimalsDatesAndEnglishTerms() {
        var terms = KeywordQueryTerms.extract("王强的成本上限是0.42元，日期2026-10-05，工具Jsoup。");

        assertTrue(terms.containsAll(List.of("王强", "上限", "0.42", "2026-10-05", "jsoup")), terms.toString());
    }

    @Test
    void repeatedKeywordsDoNotInflateCoverage() {
        assertEquals(KeywordQueryTerms.extract("故障 上报 王强"),
                KeywordQueryTerms.extract("故障 故障 上报 王强 上报 王强"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Jsoup timeout", "timeout OR extract", "1024", "0.42"})
    void englishAndNumericQueriesUseOnlyTheExistingFullTextPath(String query) {
        assertTrue(KeywordQueryTerms.extract(query).isEmpty());
    }

    @Test
    void questionWordsAloneDoNotCreateBroadFallbackTerms() {
        assertTrue(KeywordQueryTerms.extract("请问 什么 多少 如何 是否").isEmpty());
    }

    @Test
    void mixedFullWidthEnglishAndNumbersAreNormalized() {
        var terms = KeywordQueryTerms.extract("模型ＪＳＯＵＰ使用１０２４维。");

        assertTrue(terms.containsAll(List.of("jsoup", "1024")), terms.toString());
    }

    @Test
    void parallelTaskQueriesHaveIndependentDeterministicTerms() {
        String query = "故障 上报 王强";
        List<String> expected = KeywordQueryTerms.extract(query);
        var results = IntStream.range(0, 16)
                .mapToObj(ignored -> CompletableFuture.supplyAsync(() -> KeywordQueryTerms.extract(query)))
                .toList();

        for (var result : results) assertEquals(expected, result.join());
    }
}
