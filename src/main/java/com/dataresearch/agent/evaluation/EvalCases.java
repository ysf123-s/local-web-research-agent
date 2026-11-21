package com.dataresearch.agent.evaluation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 读取并校验冻结题集。题目或本地资料与冻结清单的 SHA-256 不一致时拒绝运行，防止看到结果后改题。
 * 哈希按 UTF-8、去掉 BOM、换行统一为 LF 计算，不受 Git 换行转换影响。
 */
public final class EvalCases {

    public static final String DEFAULT_LOCATION = "classpath:evaluation/agent";
    private static final Set<String> ROUTES = Set.of("DIRECT", "LOCAL_DATA", "WEB", "BOTH");
    private static final Set<String> MODES = Set.of("", "SIMPLE", "DEEP");
    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9-]{0,63}");
    private static final Pattern CORPUS_FILE = Pattern.compile("[A-Za-z0-9._-]+\\.md");

    private EvalCases() {
    }

    /** fingerprint 汇总题集与资料的哈希，写进每次运行的记录，对比时确认用的是同一份题集。 */
    public record Loaded(EvalCaseSet set, Map<String, String> corpus, Map<String, String> hashes,
            String fingerprint) {
    }

    /** 冻结清单：各文件的 SHA-256。 */
    public record Manifest(String frozenOn, String note, Map<String, String> sha256) {
        public Manifest {
            sha256 = sha256 == null ? Map.of() : Map.copyOf(sha256);
        }
    }

    /** allowUnfrozen 只用于编写新题时试跑；正式评测必须与冻结清单一致。 */
    public static Loaded load(String location, ObjectMapper mapper, boolean allowUnfrozen) {
        ResourceLoader loader = new DefaultResourceLoader();
        String casesText = read(loader, location, "cases.json");
        EvalCaseSet set;
        try {
            set = mapper.readValue(normalize(casesText), EvalCaseSet.class);
        }
        catch (JsonProcessingException exception) {
            throw new IllegalStateException("题集 JSON 无法解析: " + exception.getOriginalMessage(), exception);
        }
        validate(set);
        Map<String, String> corpus = new LinkedHashMap<>();
        Map<String, String> hashes = new TreeMap<>();
        hashes.put("cases.json", sha256(casesText));
        for (EvalCaseSet.CorpusDoc doc : set.corpus()) {
            String text = read(loader, location, "corpus/" + doc.file());
            corpus.put(doc.sourceId(), normalize(text));
            hashes.put("corpus/" + doc.file(), sha256(text));
        }
        if (!allowUnfrozen) {
            Manifest manifest;
            try {
                manifest = mapper.readValue(normalize(read(loader, location, "manifest.json")), Manifest.class);
            }
            catch (JsonProcessingException exception) {
                throw new IllegalStateException("冻结清单无法解析: " + exception.getOriginalMessage(), exception);
            }
            if (!hashes.equals(new TreeMap<>(manifest.sha256()))) {
                throw new IllegalStateException("题集或本地资料与冻结清单不一致: "
                        + differences(manifest.sha256(), hashes));
            }
        }
        String fingerprint = sha256(hashes.entrySet().stream()
                .map(entry -> entry.getKey() + "=" + entry.getValue())
                .collect(Collectors.joining("\n")));
        return new Loaded(set, Collections.unmodifiableMap(corpus), Collections.unmodifiableMap(hashes), fingerprint);
    }

    /** 一次列出全部问题，便于修题；任一问题都拒绝运行。 */
    public static void validate(EvalCaseSet set) {
        List<String> problems = new ArrayList<>();
        if (set.version() < 1) problems.add("version 必须大于 0");
        if (set.cases().isEmpty()) problems.add("没有题目");
        Set<String> sourceIds = new HashSet<>();
        for (EvalCaseSet.CorpusDoc doc : set.corpus()) {
            String sourceId = doc == null || doc.sourceId() == null ? "" : doc.sourceId();
            // 固定前缀，避免评测资料覆盖用户自己的同名资料。
            if (!sourceId.startsWith("eval-")) problems.add("本地资料 sourceId 必须以 eval- 开头: " + sourceId);
            if (!sourceIds.add(sourceId)) problems.add("本地资料 sourceId 重复: " + sourceId);
            if (doc == null || doc.file() == null || !CORPUS_FILE.matcher(doc.file()).matches()) {
                problems.add("本地资料文件名不合法: " + (doc == null ? null : doc.file()));
            }
        }
        Set<String> ids = new HashSet<>();
        for (EvalCaseSet.EvalCase item : set.cases()) {
            if (item == null) {
                problems.add("题目为空");
                continue;
            }
            String id = item.id() == null ? "" : item.id();
            if (!ID.matcher(id).matches()) problems.add("题目编号不合法: " + id);
            if (!ids.add(id)) problems.add("题目编号重复: " + id);
            if (item.question().isBlank()) problems.add(id + "：问题为空");
            if (item.category().isBlank()) problems.add(id + "：缺少 category");
            for (String route : item.acceptableRoutes()) {
                if (!ROUTES.contains(route)) problems.add(id + "：未知路线 " + route);
            }
            if (!MODES.contains(item.expectedMode())) problems.add(id + "：未知模式 " + item.expectedMode());
            if (item.requiredFacts().isEmpty() && !item.expectsAbstention()) {
                problems.add(id + "：没有必要事实，也没有标为应说明无法确认");
            }
            Set<String> factIds = new HashSet<>();
            for (EvalCaseSet.Fact fact : item.requiredFacts()) {
                String factId = fact == null || fact.id() == null ? "" : fact.id();
                if (factId.isBlank() || !factIds.add(factId)) problems.add(id + "：事实编号为空或重复 " + factId);
                if (fact == null || fact.statement() == null || fact.statement().isBlank()) {
                    problems.add(id + "：事实 " + factId + " 内容为空");
                }
            }
            for (String forbidden : item.forbiddenClaims()) {
                if (forbidden == null || forbidden.isBlank()) problems.add(id + "：禁止断言为空");
            }
        }
        if (!problems.isEmpty()) throw new IllegalArgumentException("题集校验失败: " + String.join("；", problems));
    }

    public static String sha256(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(normalize(text).getBytes(StandardCharsets.UTF_8)));
        }
        catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    static String normalize(String text) {
        String value = text.startsWith("\uFEFF") ? text.substring(1) : text;
        return value.replace("\r\n", "\n");
    }

    private static String differences(Map<String, String> frozen, Map<String, String> actual) {
        Set<String> names = new TreeSet<>(frozen.keySet());
        names.addAll(actual.keySet());
        List<String> changed = new ArrayList<>();
        for (String name : names) {
            String before = frozen.get(name);
            String now = actual.get(name);
            if (before == null) changed.add(name + " 不在清单中（" + now + "）");
            else if (now == null) changed.add(name + " 已不在题集中");
            else if (!before.equals(now)) changed.add(name + " 实际 " + now);
        }
        return String.join("；", changed);
    }

    private static String read(ResourceLoader loader, String location, String name) {
        Resource resource = loader.getResource(location + "/" + name);
        if (!resource.exists()) throw new IllegalStateException("找不到评测文件: " + location + "/" + name);
        try (InputStream input = resource.getInputStream()) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        catch (IOException exception) {
            throw new IllegalStateException("读取评测文件失败: " + location + "/" + name, exception);
        }
    }
}
