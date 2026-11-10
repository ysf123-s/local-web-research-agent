package com.dataresearch.agent.service;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 以较低成本检查回答中的一条陈述与所引证据文本的词语重合度。
 * 词语重合度偏低时只记录诊断信息，不能据此判断语义支持或拒绝引用。
 * 比较项包括：相邻两个汉字组成的词组、至少 3 个字母的英文词、至少 2 位的数字。
 * 若证据完全没有陈述所使用的文字种类（例如中文陈述引用英文网页），则忽略这些无法比较的项；
 * 没有任何可比较项时，将陈述标记为 NOT_CHECKED。
 */
public final class ClaimTextCheck {
    // 已匹配
    public static final String MATCHED = "MATCHED";
    // 未匹配
    public static final String UNMATCHED = "UNMATCHED";
    // 未检查
    public static final String NOT_CHECKED = "NOT_CHECKED";

    /** 可比较的陈述词语中，至少需要达到此比例的词语出现在引用文本里。 */
    static final double MIN_MATCH_RATIO = 0.25;

    private static final Pattern TERM = Pattern.compile("\\p{IsHan}+|[a-z][a-z0-9]{2,}|[0-9]{2,}");
    private static final Pattern HAN = Pattern.compile("\\p{IsHan}");
    private static final Pattern LATIN_OR_DIGIT = Pattern.compile("[a-z0-9]");

    private ClaimTextCheck() {
    }

    /** 将所有有效引用的证据文本拼接后，对该陈述进行检查所得的结果。 */
    public static String check(String claim, String evidenceText) {
        String evidence = evidenceText == null ? "" : evidenceText.toLowerCase(Locale.ROOT);
        if (evidence.isBlank()) {
            return NOT_CHECKED;
        }
        // 判断有没有汉字
        boolean evidenceHasHan = HAN.matcher(evidence).find();
        // 判断有没有英文或数字
        boolean evidenceHasLatin = LATIN_OR_DIGIT.matcher(evidence).find();
        int comparable = 0;
        int matched = 0;
        for (String term : terms(claim)) {
            boolean han = HAN.matcher(term).find();
            if ((han && !evidenceHasHan) || (!han && !evidenceHasLatin)) {
                // 两种情况直接continue：1.汉字  没有汉字  2.没有汉字   没有任何英文数字
                continue;
            }
            comparable++;   // 分母
            if (evidence.contains(term)) {
                matched++;  // 分子
            }
        }
        if (comparable == 0) {
            return NOT_CHECKED;
        }
        return matched > 0 && matched >= MIN_MATCH_RATIO * comparable ? MATCHED : UNMATCHED;
    }

    static Set<String> terms(String text) {
        Set<String> terms = new LinkedHashSet<>();
        Matcher matcher = TERM.matcher(text == null ? "" : text.toLowerCase(Locale.ROOT));
        while (matcher.find()) {
            String token = matcher.group();
            if (HAN.matcher(token.substring(0, 1)).matches()) {
                for (int i = 0; i < token.length() - 1; i++) {
                    terms.add(token.substring(i, i + 2));
                }
            }
            else {
                terms.add(token);
            }
        }
        return terms;
    }
}
