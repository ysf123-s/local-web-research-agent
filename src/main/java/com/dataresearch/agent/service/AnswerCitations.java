package com.dataresearch.agent.service;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 根据本轮收集的证据检查最终回答中的每条陈述，并组装带编号来源的展示文本。
 * 只接受可读的带来源链接 API 片段、网页段落或本地检索命中中已有的证据编号。
 * 词语重合度仅作为诊断记录，不会因此删除已有的可读引用。
 * 这些来源是否共同支持该陈述，仍由回答模型负责判断。
 */
public final class AnswerCitations {

    static final String UNSUPPORTED_MARK = "〔无证据支持〕";

    private AnswerCitations() {
    }

    /** 回答模型输出的一条陈述，以及它声明所依赖的证据编号。 */
    public record Claim(String text, List<String> evidenceIds) {
    }

    /**
     * 可引用的证据：kind 为 WEB（API 片段或网页段落）或 LOCAL（本地检索命中）。
     * text 是陈述检查所使用的证据原文，不会随 API 响应返回。
     */
    public record SourceRef(String id, String kind, String title, String url,
            @JsonIgnore String text) {
        public SourceRef(String id, String kind, String title, String url) {
            this(id, kind, title, url, "");
        }

        public SourceRef {
            text = text == null ? "" : text;
        }
    }

    /**
     * supported 表示至少一个引用编号能对应到本轮收集的可读证据；
     * 它表示引用可用，不是语义上的支持结论。mismatchedEvidenceIds 是保留的 evidenceIds 中
     * 词语重合度偏低的诊断子集，不是已删除的引用列表。只要一个来源匹配，textCheck 就为 MATCHED；
     * 没有来源匹配且至少一个来源重合度偏低时为 UNMATCHED；其他情况为 NOT_CHECKED，
     * 例如中文陈述引用英文网页、没有可比较词语时。
     */
    public record CheckedClaim(String text, List<String> evidenceIds,
            List<String> invalidEvidenceIds, List<String> mismatchedEvidenceIds,
            String textCheck, boolean supported) {
    }

    /**
     *
     * @param answer                // 最终编排好的回答文本
     * @param claims                // LLM返回的每一条结论的体检清单
     * @param sources               // 被引用的参考文献列表，按照[1]、[2] 顺序排列
     * @param unsupportedClaims     // 误证据支撑的结论数
     * @param invalidCitations      // 凭空捏造的假设引用数
     * @param mismatchedCitations   // 疑似脱节的引用数
     */
    public record CitedAnswer(String answer, List<CheckedClaim> claims, List<SourceRef> sources,
            int unsupportedClaims, int invalidCitations, int mismatchedCitations) {
    }

    /** 包含带来源链接的 API 片段、网页段落和本地命中；排除只有 URL 的候选来源。 */
    public static List<SourceRef> citableSources(Object webRaw, Object localRaw, ObjectMapper mapper) {
        Map<String, SourceRef> refs = new LinkedHashMap<>();
        if (webRaw instanceof List<?> values) {
            for (Object value : values) {
                AiSearchService.WebSource source = mapper.convertValue(value, AiSearchService.WebSource.class);
                if (source == null || !source.hasEvidence()) continue;
                refs.putIfAbsent(key(source.evidenceId()), new SourceRef(
                        source.evidenceId(), "WEB", source.title(), source.url(), source.evidenceText()));
            }
        }
        if (localRaw instanceof List<?> values) {
            for (Object value : values) {
                JsonNode hit = mapper.valueToTree(value);
                String id = text(hit.path("id"));
                if (id.isBlank()) continue;
                String title = text(hit.path("parentTitle"));
                if (title.isBlank()) {
                    title = text(hit.path("metadata").path("sourceId"));
                }
                String evidence = text(hit.path("text")) + "\n" + text(hit.path("parentText"));
                if (evidence.isBlank()) continue;
                refs.putIfAbsent(key(id), new SourceRef(id, "LOCAL", title, "", evidence));
            }
        }
        return List.copyOf(refs.values());
    }

    // 最后一个总结节点拿到输出后，对结论做三大区块，1.结论 2.未确认部分 3.来源
    public static CitedAnswer assemble(List<Claim> claims, String unresolved, List<SourceRef> available) {
        Map<String, SourceRef> byKey = new HashMap<>();
        // 统计下搜索到的证据
        for (SourceRef ref : available == null ? List.<SourceRef>of() : available) {
            if (ref == null || key(ref.id()).isBlank() || ref.text().isBlank()) continue;
            byKey.putIfAbsent(key(ref.id()), ref);
        }
        Map<String, Integer> numbers = new LinkedHashMap<>();
        List<SourceRef> cited = new ArrayList<>();
        List<CheckedClaim> checked = new ArrayList<>();
        List<String> lines = new ArrayList<>();
        int unsupported = 0;
        int invalid = 0;
        int mismatched = 0;

        for (Claim claim : claims == null ? List.<Claim>of() : claims) {
            if (claim == null || claim.text() == null || claim.text().isBlank()) continue;
            String text = claim.text().strip();
            // 有这个证据
            Set<String> valid = new LinkedHashSet<>();
            // 没有这个证据
            Set<String> rejected = new LinkedHashSet<>();
            Set<String> mismatchedIds = new LinkedHashSet<>();
            boolean anyMatched = false;

            // 一个结论可以有多个支撑它的证据，这里的是证据编号
            for (String raw : claim.evidenceIds() == null ? List.<String>of() : claim.evidenceIds()) {
                if (raw == null || raw.isBlank()) continue;
                SourceRef ref = byKey.get(key(raw));
                if (ref == null) {
                    rejected.add(raw.strip());
                    continue;
                }
                valid.add(ref.id());
                // 对词结果只作诊断；单份资料可能只支持组合结论的一部分，不能据此删引用。
                String result = ClaimTextCheck.check(text, ref.text());
                if (ClaimTextCheck.UNMATCHED.equals(result)) {
                    // 结论和证据对不上
                    mismatchedIds.add(ref.id());
                }
                anyMatched |= ClaimTextCheck.MATCHED.equals(result);
            }
            // 累加“凭空捏造/无效的引用编号”总数。
            invalid += rejected.size();
            // 累加“词语重合度不达标（疑似脱节）的引用”总数。
            mismatched += mismatchedIds.size();

            String textCheck = anyMatched ? ClaimTextCheck.MATCHED
                    : !mismatchedIds.isEmpty() ? ClaimTextCheck.UNMATCHED : ClaimTextCheck.NOT_CHECKED;

            StringBuilder line = new StringBuilder(text);
            if (valid.isEmpty()) {
                unsupported++;
                line.append(' ').append(UNSUPPORTED_MARK);
            }
            else {
                // 这里是证据的情况创建标签，1，2、3
                line.append(' ');
                for (String id : valid) {
                    Integer number = numbers.get(id);
                    if (number == null) {
                        number = numbers.size() + 1;
                        numbers.put(id, number);
                        cited.add(byKey.get(key(id)));
                    }
                    line.append('[').append(number).append(']');
                }
            }
            lines.add(line.toString());
            checked.add(new CheckedClaim(text, List.copyOf(valid), List.copyOf(rejected),
                    List.copyOf(mismatchedIds), textCheck, !valid.isEmpty()));
        }

        return new CitedAnswer(render(lines, unresolved, cited), List.copyOf(checked),
                List.copyOf(cited), unsupported, invalid, mismatched);
    }

    // 将三个结果拼接
    private static String render(List<String> lines, String unresolved, List<SourceRef> cited) {
        StringBuilder answer = new StringBuilder(String.join("\n", lines));
        if (unresolved != null && !unresolved.isBlank()) {
            if (!answer.isEmpty()) answer.append("\n\n");
            answer.append("未能确认：").append(unresolved.strip());
        }
        if (!cited.isEmpty()) {
            answer.append("\n\n来源：");
            for (int i = 0; i < cited.size(); i++) {
                answer.append('\n').append('[').append(i + 1).append("] ").append(sourceLine(cited.get(i)));
            }
        }
        return answer.toString();
    }

    private static String sourceLine(SourceRef ref) {
        if ("LOCAL".equals(ref.kind())) {
            String title = ref.title().isBlank() ? ref.id() : ref.title();
            return "本地资料：" + title + "（" + ref.id() + "）";
        }
        String head = ref.title().isBlank() ? ref.url() : ref.title() + " — " + ref.url();
        return head + "（" + ref.id() + "）";
    }

    private static String key(String id) {
        return id == null ? "" : id.strip().toLowerCase(Locale.ROOT);
    }

    private static String text(JsonNode node) {
        return node.isTextual() ? node.asText() : "";
    }
}
