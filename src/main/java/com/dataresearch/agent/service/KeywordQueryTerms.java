package com.dataresearch.agent.service;

import com.huaban.analysis.jieba.JiebaSegmenter;

import java.text.Normalizer;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 为中文词法后备检索在本地拆分查询词，不改变原始研究问题。 */
final class KeywordQueryTerms {
    private static final int MAX_TERMS = 64;
    private static final Pattern HAN = Pattern.compile("\\p{IsHan}");
    private static final Pattern TOKEN = Pattern.compile("\\p{IsHan}+|[a-z0-9]+(?:[._+/-][a-z0-9]+)*");
    private static final JiebaSegmenter SEGMENTER = new JiebaSegmenter();
    private static final Set<String> STOP_WORDS = Set.of(
            "多少", "什么", "哪些", "哪个", "如何", "怎么", "是否", "哪里", "为何", "为什么",
            "请问", "查找", "查明", "查询", "核实", "说明", "提供", "对应", "相关", "根据", "以及",
            "需要", "这个", "那个");

    private KeywordQueryTerms() {
    }

    static List<String> extract(String query) {
        String normalized = Normalizer.normalize(query, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        // 纯英文查询保留既有 PostgreSQL 全文检索的查询语义。
        if (!HAN.matcher(normalized).find()) return List.of();
        Set<String> terms = new LinkedHashSet<>();
        Matcher matcher = TOKEN.matcher(normalized);
        while (matcher.find() && terms.size() < MAX_TERMS) {
            String token = matcher.group();
            if (HAN.matcher(token).find()) {
                for (String word : SEGMENTER.sentenceProcess(token)) {
                    if (word.length() >= 2 && !STOP_WORDS.contains(word)) terms.add(word);
                    if (terms.size() == MAX_TERMS) break;
                }
            }
            else {
                terms.add(token);
            }
        }
        return List.copyOf(terms);
    }
}
