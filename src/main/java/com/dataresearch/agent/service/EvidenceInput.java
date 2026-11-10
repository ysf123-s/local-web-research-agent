package com.dataresearch.agent.service;

import com.dataresearch.agent.context.ModelInputBudget;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.ai.chat.prompt.PromptTemplate;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** 只缩减模型输入副本；数据库、图状态和原始任务结果保持完整。 */
public final class EvidenceInput {
    private static final String OMITTED = "…[原文已节选，省略部分内容]";
    private static final String WITHHELD = "…[预算不足以保留事实和限定条件，此来源正文未展示，已省略]";
    private static final Pattern SENTENCE_END = Pattern.compile("(?<=[。！？!?；;])|(?<=\\.)(?=\\s|$)|\\R+");
    // 仅作保守的选段保护，不是语义分析；陌生表达仍需由证据节点和回答模型核对。
    private static final Pattern QUALIFIER = Pattern.compile(
            "仅|只限|不(?:支持|能|得|可|允许|适用|是)|未(?:支持|提供|确认|发布)|无法|除非|但|否则|必须|需要"
                    + "|至少|至多|最多|最少|上限|下限|平均|估算|可能|默认|截至|预览|测试版|实验性"
                    + "|\\b(?:only|not|no|cannot|must|requires?|required|unless|except|limited|limits?"
                    + "|maximum|minimum|at most|at least|up to|may|might|preview|beta|experimental"
                    + "|deprecated|without|as of)\\b", Pattern.CASE_INSENSITIVE);
    private final ObjectMapper mapper;
    private final ModelInputBudget budget;
    private final String question;
    private final List<Map<String, String>> local;
    private final List<Map<String, String>> web;

    // 这个findings的含义是：deep模式下，每一个子任务都会产生一份结果文档，其中一个字段就是网页证据支撑的网页的编号ID
    private final List<Map<String, Object>> findings;

    private final List<Map<String, String>> unresolved;
    private Set<String> visibleIds = Set.of();
    private Set<String> readableIds = Set.of();
    private Set<String> withheldIds = Set.of();
    private Set<String> visibleWebUrls = Set.of();
    private boolean readableLocal;
    private boolean readableWeb;

    public EvidenceInput(ObjectMapper mapper, ModelInputBudget budget, String question,
            Object localRaw, Object webRaw, Object findingsRaw, Object unresolvedRaw, boolean answerOnly) {
        this.mapper = mapper;
        this.budget = budget;
        this.question = question;
        this.local = EvidenceProjection.localEvidence(localRaw, mapper).stream().map(hit -> {
            Map<String, String> item = new LinkedHashMap<>();
            item.put("id", text(hit.id()));
            item.put("parentTitle", text(hit.parentTitle()));
            // 父文已包含命中片段时仅发送一份正文；不要携带融合分数、大元数据等检索内部字段。
            String child = text(hit.text()), parent = text(hit.parentText());
            item.put("text", parent.contains(child) ? parent : child.contains(parent) ? child : child + "\n" + parent);
            Map<String, Object> meta = hit.metadata() == null ? Map.of() : hit.metadata();
            item.put("source", text(meta.getOrDefault("source", meta.getOrDefault("sourceId", ""))));
            item.put("publishedAt", text(meta.getOrDefault("publishedAt", meta.getOrDefault("date", ""))));
            return item;
        }).toList();
        this.web = answerOnly ? EvidenceProjection.citableWeb(webRaw, mapper)
                : EvidenceProjection.candidateWeb(webRaw, mapper);
        this.findings = EvidenceProjection.supportedFindings(findingsRaw, mapper);
        this.unresolved = EvidenceProjection.unresolvedFindings(unresolvedRaw, mapper);
    }

    // 判断是超过token限制的。超过了就切割，舍弃写没有用的，主要就是每一部分和cap比大小，比他大就有筛选切割处理
    public String fit(PromptTemplate template, Map<String, Object> fixed, long allowance) {
        // int的最大字符容量
        int cap = Integer.MAX_VALUE;
        // local:本地向量数据库搜索出的总条数，Web：网页搜索出来的材料的总条数
        int localCount = local.size(), webCount = web.size();
        Set<String> withheld = new LinkedHashSet<>();
        while (true) {
            List<Map<String, String>> selectedLocal = project(local, localCount, cap);
            List<Map<String, String>> selectedWeb = project(web, webCount, cap);
            // 统计因上下文不够，而全部删除的id
            for (var item : selectedLocal) if (WITHHELD.equals(item.get("text"))) withheld.add(item.get("id"));
            for (var item : selectedWeb) if (WITHHELD.equals(item.get("content"))) withheld.add(item.get("evidenceId"));
            // 这次给大模型看了哪些候选材料 的id
            Set<String> localIds = ids(selectedLocal, "id");
            Set<String> webIds = ids(selectedWeb, "evidenceId");

            // 这次大模型到底能读到哪几篇的真实正文 的Id，这个比上面的多了些判断:有没有URL，正文是不是有内容
            Set<String> readableLocalIds = bodyIds(selectedLocal, "id", "text", false);
            Set<String> readableWebIds = bodyIds(selectedWeb, "evidenceId", "content", true);

            Map<String, Object> values = new HashMap<>(fixed);
            values.put("localEvidence", json(selectedLocal));
            values.put("webEvidence", json(selectedWeb));
            values.put("researchFindings", json(linkFindings(readableLocalIds, readableWebIds, cap)));
            values.put("unresolvedFindings", json(project(unresolved, unresolved.size(), cap)));

            if (values.containsKey("webAnswer"))
                values.put("webAnswer", excerpt(text(values.get("webAnswer")), cap));

            boolean dropped = localCount < local.size() || webCount < web.size();
            if (dropped) values.put("webEvidence", values.get("webEvidence")
                    + "\n[输入预算限制：部分证据未展示，任务引用仅对应已展示编号；请说明无法确认的部分。]");

            String input = template.render(values);

            if (budget.userTokens(input) <= allowance) {
                Set<String> visible = new LinkedHashSet<>(localIds);
                visible.addAll(webIds);
                visibleIds = Set.copyOf(visible);
                Set<String> readable = new LinkedHashSet<>(readableLocalIds);
                readable.addAll(readableWebIds);
                readableIds = Set.copyOf(readable);
                withheldIds = Set.copyOf(withheld);
                Set<String> urls = new LinkedHashSet<>();
                for (var item : selectedWeb) if (!text(item.get("url")).isBlank()) urls.add(item.get("url"));
                visibleWebUrls = Set.copyOf(urls);
                readableLocal = !readableLocalIds.isEmpty();
                readableWeb = !readableWebIds.isEmpty();
                return input;
            }
            if (cap == Integer.MAX_VALUE) {
                // 从最长材料开始逐步缩减，限制总轮数；不截断 fixed 中的用户问题或节点规则。
                cap = Math.max(128, Math.min(65536, longestBody() / 2));
            }
            else if (cap > 128) cap = Math.max(128, cap / 2);
            else if (localCount + webCount > 0) {
                // 正文仍装不下时去掉尾部来源，并同步删除任务引用；来源编号与 URL 从不截断。
                if (webCount >= localCount && webCount > 0) webCount--;
                else localCount--;
            }
            else throw new ModelInputBudget.Exceeded("当前问题、规则或必要任务信息超过模型输入预算");
        }
    }

    /** 本次展示的来源编号；部分来源可能只剩身份信息，用于候选补读。 */
    public Set<String> visibleIds() { return visibleIds; }

    /** 最终引用只接受实际展示了正文的来源，不能借原始状态绕过正文省略。 */
    public Set<String> readableIds() { return readableIds; }

    /** 预算无法同时容纳事实和明显限定条件而未展示正文的来源。 */
    public Set<String> withheldIds() { return withheldIds; }

    /** 补读可以选择已展示但还没有正文的 URL，不能借用已被预算裁掉的候选。 */
    public Set<String> visibleWebUrls() { return visibleWebUrls; }

    /** 按当前输入检查最低证据条件；WEB/BOTH 保留原有的网页证据要求，不判断语义充分性。 */
    public boolean hasReadableEvidence(String route) {
        return switch (route) {
            case "LOCAL_DATA" -> readableLocal;
            case "WEB", "BOTH" -> readableWeb;
            default -> false;
        };
    }

    // 拆掉所有的解释说明，看是否剩下东西
    private boolean readableBody(String value) {
        return !text(value).replace(OMITTED, "")
                .replace(WITHHELD, "")
                .replace("…[省略]…", "").isBlank();
    }

    // 把每份材料的唯一ID批量提前出来
    private Set<String> bodyIds(List<Map<String, String>> items, String idKey, String bodyKey, boolean requireUrl) {
        Set<String> ids = new LinkedHashSet<>();
        for (var item : items) {
            String id = text(item.get(idKey));
            if (!id.isBlank() && readableBody(item.get(bodyKey))
                    && (!requireUrl || !text(item.get("url")).isBlank())) ids.add(id);
        }
        return ids;
    }

    // 找当前证据中最长的那个的长度
    private int longestBody() {
        int longest = 256;
        for (var item : local) for (String value : item.values()) longest = Math.max(longest, value.length());
        for (var item : web) for (String value : item.values()) longest = Math.max(longest, value.length());
        return longest;
    }

    // 将搜索到的内容能切割节选的就进行切割
    private List<Map<String, String>> project(List<Map<String, String>> items, int count, int cap) {
        List<Map<String, String>> result = new ArrayList<>();
        for (var item : items.subList(0, count)) {
            Map<String, String> copy = new LinkedHashMap<>();
            item.forEach((key, value) -> copy.put(key, switch (key) {
                // 第一类：身份与状态元数据，保持原样
                case "id", "evidenceId", "taskId", "url", "source", "publishedAt",
                     "fetchStatus", "evidenceOrigin", "status", "evidenceStatus" -> value;
                // content 已包含已抓取正文时不再携带重复的 snippet。
                case "snippet" -> !text(item.get("content")).isBlank() ? "" : excerpt(value, cap);
                default -> excerpt(value, cap);
            }));
            result.add(copy);
        }
        return result;
    }

    // 更新deep模式下的信息，比如信息过长，网页后本地的证据信息因为token过大导致的被去除时，更新子任务的信息
    private List<Map<String, Object>> linkFindings(Set<String> localIds, Set<String> webIds, int cap) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (var finding : findings) {
            Map<String, Object> copy = new LinkedHashMap<>(finding);
            // question:子问题的问题描述，successCriteria:子问题的验收标准
            for (String key : List.of("question", "successCriteria"))
                // 检验防止过长浪费token
                copy.put(key, excerpt(text(copy.get(key)), cap));

            List<String> localRefs = refs(finding.get("localEvidenceIds"), localIds);
            List<String> webRefs = refs(finding.get("webEvidenceIds"), webIds);
            copy.put("localEvidenceIds", localRefs);
            copy.put("webEvidenceIds", webRefs);
            if (!localRefs.equals(finding.get("localEvidenceIds")) || !webRefs.equals(finding.get("webEvidenceIds"))) {
                copy.put("evidenceOmitted", true);
            }
            result.add(copy);
        }
        return result;
    }

    // 筛选剪切后，还存在的支持当前子问题成立的网页的Id，或是本地证据ID
    private List<String> refs(Object raw, Set<String> visible) {
        if (!(raw instanceof List<?> values)) return List.of();
        return values.stream().map(String::valueOf).filter(visible::contains).toList();
    }

    private Set<String> ids(List<Map<String, String>> items, String key) {
        Set<String> ids = new LinkedHashSet<>();
        for (var item : items) if (!text(item.get(key)).isBlank()) ids.add(item.get(key));
        return ids;
    }

    private record Passage(int start, int end, int score, boolean qualifier) {
        int length() { return end - start; }
    }

    /**
     * 切分筛选，为了省token
     * 优先保留完整句子和明显限定条件；放不下时不单独展示能力句，原始资料仍完整保留。
     * 最后返回处理后的string
     */
    private String excerpt(String original, int cap) {
        if (original.length() <= cap) return original;
        List<String> terms = terms();
        List<Passage> passages = new ArrayList<>();
        var boundaries = SENTENCE_END.matcher(original);
        int start = 0;
        while (boundaries.find()) {
            // 对内容切割后都在passages中
            addPassage(passages, original, start, boundaries.end(), cap, terms);
            start = boundaries.end();
        }
        // 收尾
        addPassage(passages, original, start, original.length(), cap, terms);
        // 排序
        List<Passage> ranked = passages.stream()
                .sorted(Comparator.comparingInt(Passage::score).reversed()  // 排序按照得分来
                .thenComparingInt(Passage::start)).toList();                // 得分相同，按照起始位置来
        Set<Passage> selected = new LinkedHashSet<>();
        // 分出有特殊限定词的
        passages.stream().filter(Passage::qualifier).forEach(selected::add);
        if (!ranked.isEmpty()) selected.add(ranked.get(0));
        // 计算和
        int used = selected.stream().mapToInt(Passage::length).sum();
        // 所有识别到的限定句与最相关事实一起保留；不能只留下肯定描述或半句限制。
        if (used > cap) return WITHHELD;
        // 有限定词的直接在里面，这里加的是没有限定词的从得分高的开始加
        for (Passage passage : ranked) {
            if (!selected.contains(passage) && used + passage.length() <= cap) {
                selected.add(passage);
                used += passage.length();
            }
        }
        StringBuilder value = new StringBuilder();
        int priorEnd = 0;
        // 用stream排序，按照起始位置来，维持原文的顺序
        for (Passage passage : selected.stream().sorted(Comparator.comparingInt(Passage::start)).toList()) {
            if (priorEnd != passage.start()) value.append("…[省略]…");
            value.append(original, passage.start(), passage.end());
            priorEnd = passage.end();
        }
        // 返回处理好的结果
        return value.append(OMITTED).toString();
    }

    // 对snippet中的内容进行切割，orginal表示原文，start到end就是一次要处理的数据
    private void addPassage(List<Passage> passages, String original, int start, int end, int cap, List<String> terms) {
        if (end <= start || original.substring(start, end).isBlank()) return;
        String sentence = original.substring(start, end);
        // 判断是否有转折词
        boolean qualifier = QUALIFIER.matcher(sentence).find();
        if (qualifier || end - start <= cap) {
            passages.add(new Passage(start, end, score(sentence, terms), qualifier));
            return;
        }
        // 没有敏感限定词或在内容超过cap时，强行切割
        int width = Math.min(320, cap);
        for (int position = start; position < end;) {
            int next = Math.min(end, position + width);
            // 这是针对某些特殊字符，一个字符占两普通字符的位置，防止切割导致数据不完整
            if (next < end && Character.isHighSurrogate(original.charAt(next - 1))) next--;
            passages.add(new Passage(position, next, score(original.substring(position, next), terms), false));
            position = next;
        }
    }

    // 比较句子中的关键词个数，作为得分
    private int score(String value, List<String> terms) {
        String lower = value.toLowerCase(java.util.Locale.ROOT);
        int score = 0;
        for (String term : terms) if (lower.contains(term)) score++;
        return score;
    }

    // 把问题切成一个一个关键词返回
    private List<String> terms() {
        Set<String> terms = new LinkedHashSet<>();
        for (String term : question.toLowerCase(java.util.Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
            // 过滤单字
            if (term.length() < 2) continue;
            // 如果有中文，提前其中的中文词
            if (term.codePoints().anyMatch(cp -> Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN)) {
                for (int i = 0; i + 1 < term.length() && terms.size() < 32; i++) terms.add(term.substring(i, i + 2));
            }
            // 如果是英文数字，保留整词
            else if (terms.size() < 32) terms.add(term);
        }
        return List.copyOf(terms);
    }

    // 序列化
    private String json(Object value) {
        try { return mapper.writeValueAsString(value); }
        catch (JsonProcessingException exception) { throw new IllegalStateException("证据输入序列化失败", exception); }
    }

    private static String text(Object value) { return value == null ? "" : String.valueOf(value); }
}
