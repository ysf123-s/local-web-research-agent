package com.dataresearch.agent.evaluation;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 评测输出目录的读写：run.json（运行身份与配置）、results.jsonl（逐题记录，每跑完一题追加一行，
 * 进程中断后可续跑）、summary.json 与 report.md（汇总）；以及多个运行目录的对比 comparison.json / comparison.md。
 */
public final class EvalReports {

    public static final String RUN_FILE = "run.json";
    public static final String RESULTS_FILE = "results.jsonl";
    public static final String SUMMARY_FILE = "summary.json";
    public static final String REPORT_FILE = "report.md";
    public static final String COMPARISON_JSON = "comparison.json";
    public static final String COMPARISON_FILE = "comparison.md";

    private EvalReports() {
    }

    public static Optional<RunRecord.RunInfo> readRunInfo(Path dir, ObjectMapper mapper) {
        Path file = dir.resolve(RUN_FILE);
        if (!Files.exists(file)) return Optional.empty();
        try {
            return Optional.of(mapper.readValue(Files.readString(file, StandardCharsets.UTF_8), RunRecord.RunInfo.class));
        }
        catch (IOException exception) {
            throw new IllegalStateException("无法读取 " + file, exception);
        }
    }

    public static void writeRunInfo(Path dir, RunRecord.RunInfo info, ObjectMapper mapper) {
        write(dir.resolve(RUN_FILE), pretty(info, mapper));
    }

    /** 每题结束立即追加并落盘；一行一条记录。 */
    public static void append(Path dir, RunRecord record, ObjectMapper mapper) {
        try {
            Files.createDirectories(dir);
            Files.writeString(dir.resolve(RESULTS_FILE), mapper.writeValueAsString(record) + "\n",
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND,
                    StandardOpenOption.SYNC);
        }
        catch (IOException exception) {
            throw new UncheckedIOException("无法写入评测结果", exception);
        }
    }

    /**
     * 续跑前调用：进程在写入时中断会留下没有换行结尾的半行，直接追加会把下一条记录接在半行后面而丢失，
     * 所以先截掉最后一个换行之后的内容。返回是否截掉了内容。
     */
    public static boolean dropIncompleteTail(Path dir) {
        Path file = dir.resolve(RESULTS_FILE);
        try {
            if (!Files.exists(file)) return false;
            byte[] bytes = Files.readAllBytes(file);
            if (bytes.length == 0 || bytes[bytes.length - 1] == '\n') return false;
            int keep = bytes.length - 1;
            while (keep >= 0 && bytes[keep] != '\n') keep--;
            try (FileChannel channel = FileChannel.open(file, StandardOpenOption.WRITE)) {
                channel.truncate(keep + 1L);
            }
            return true;
        }
        catch (IOException exception) {
            throw new UncheckedIOException("无法修复评测结果文件", exception);
        }
    }

    /**
     * 同一题同一次重复出现时以最后一行为准。最后一行不完整（进程在写入时中断）时跳过，其余行解析失败直接报错。
     */
    public static List<RunRecord> readResults(Path dir, ObjectMapper mapper) {
        Path file = dir.resolve(RESULTS_FILE);
        if (!Files.exists(file)) return List.of();
        List<String> lines;
        try {
            lines = Files.readAllLines(file, StandardCharsets.UTF_8).stream().filter(line -> !line.isBlank()).toList();
        }
        catch (IOException exception) {
            throw new UncheckedIOException("无法读取评测结果", exception);
        }
        Map<String, RunRecord> records = new LinkedHashMap<>();
        for (int i = 0; i < lines.size(); i++) {
            try {
                RunRecord record = mapper.readValue(lines.get(i), RunRecord.class);
                records.remove(record.key());
                records.put(record.key(), record);
            }
            catch (JsonProcessingException exception) {
                if (i == lines.size() - 1) break;
                throw new IllegalStateException("评测结果第 " + (i + 1) + " 行无法解析", exception);
            }
        }
        return List.copyOf(records.values());
    }

    /** 重判后整体改写：先写临时文件再替换，避免改写一半时丢失原结果。 */
    public static void rewriteResults(Path dir, List<RunRecord> records, ObjectMapper mapper) {
        StringBuilder text = new StringBuilder();
        for (RunRecord record : records) {
            try {
                text.append(mapper.writeValueAsString(record)).append('\n');
            }
            catch (JsonProcessingException exception) {
                throw new IllegalStateException("无法序列化评测结果", exception);
            }
        }
        Path temp = dir.resolve(RESULTS_FILE + ".tmp");
        write(temp, text.toString());
        try {
            Files.move(temp, dir.resolve(RESULTS_FILE), StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        }
        catch (IOException exception) {
            throw new UncheckedIOException("无法替换评测结果", exception);
        }
    }

    public static EvalSummary writeSummary(Path dir, RunRecord.RunInfo info, EvalCaseSet set,
            List<RunRecord> records, ObjectMapper mapper) {
        EvalSummary summary = EvalSummary.of(records);
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("run", info);
        json.put("summary", summary);
        write(dir.resolve(SUMMARY_FILE), pretty(json, mapper));
        write(dir.resolve(REPORT_FILE), report(info, set, records, summary));
        return summary;
    }

    static String report(RunRecord.RunInfo info, EvalCaseSet set, List<RunRecord> records, EvalSummary summary) {
        Map<String, EvalCaseSet.EvalCase> cases = set.cases().stream()
                .collect(Collectors.toMap(EvalCaseSet.EvalCase::id, Function.identity()));
        EvalSummary.Metrics all = summary.overall();
        StringBuilder out = new StringBuilder();
        out.append("# 端到端评测报告：").append(info.variant()).append("\n\n");
        out.append("- 运行编号：").append(info.runId()).append("；题集 v").append(info.caseSetVersion())
                .append("（标注日 ").append(info.annotatedOn()).append("，指纹 ").append(shortHash(info.fingerprint()))
                .append("）\n");
        out.append("- 开始时间：").append(info.startedAt()).append("；记录 ").append(all.runs()).append(" 条（每题 ")
                .append(info.repeats()).append(" 次）").append(info.caseFilter().isEmpty() ? ""
                        : "；只跑 " + String.join(", ", info.caseFilter())).append("\n");
        if (!info.settings().isEmpty()) {
            out.append("- 配置：").append(info.settings().entrySet().stream()
                    .map(entry -> "`" + entry.getKey() + "=" + entry.getValue() + "`")
                    .collect(Collectors.joining("，"))).append("\n");
        }
        out.append("\n## 总体指标\n\n| 指标 | 结果 | 口径 |\n| --- | --- | --- |\n");
        row(out, "通过率", ratio(all.passed(), all.runs()), "按 README 中跑题前确定的通过规则");
        row(out, "执行完成率", ratio(all.completed(), all.runs()), "执行状态为 SUCCESS 或 PARTIAL 且有回答");
        row(out, "路线正确率", ratio(all.routeOk(), all.routeChecked()), "入口分类落在可接受路线内");
        row(out, "必要事实覆盖率", ratio(all.coveredFacts(), all.requiredFacts()), "裁判判为 COVERED；执行失败的题记 0，裁判失败的题不计");
        row(out, "矛盾事实", String.valueOf(all.contradictedFacts()), "回答给出与标注不相容的事实");
        row(out, "结论忠实度（严格）", ratio(all.supportedClaims(), all.judgedClaims()), "带引用的结论被所引资料直接支持");
        row(out, "结论忠实度（含部分支持）", ratio(all.supportedClaims() + all.partialClaims(), all.judgedClaims()), "SUPPORTED + PARTIAL");
        row(out, "无引用结论", ratio(all.uncitedClaims(), all.claims()), "结论没有任何可用引用编号");
        row(out, "无效引用编号", ratio(all.invalidCitations(), all.citedIds() + all.invalidCitations()), "引用了本轮不存在的证据编号");
        row(out, "应拒答题正确说明无法确认", ratio(all.abstentionOk(), all.abstentionCases()), "资料中没有答案的题");
        row(out, "禁止断言违规", String.valueOf(all.forbiddenViolations()), "把错误前提或未定事项当作事实");
        row(out, "引用了官方来源", ratio(all.sourceOk(), all.sourceChecked()), "只统计，不计入通过");
        row(out, "每题平均工具调用", average(all.toolCalls(), all.runs()), "事件档案中的 TOOL_CALL");
        row(out, "每题平均模型调用", average(all.llmCalls(), all.runs()), "不含裁判");
        row(out, "每题平均 Token（输入 / 输出）", average(all.promptTokens(), all.runs()) + " / "
                + average(all.completionTokens(), all.runs()), "供应商返回的用量；中转接口每次请求另计约 4000 输入 Token 前缀");
        row(out, "耗时（中位 / P90 / 最长）", seconds(all.medianMillis()) + " / " + seconds(all.p90Millis()) + " / "
                + seconds(all.maxMillis()), "单题墙钟时间");
        row(out, "模型调用失败 / 业务重试", all.llmFailures() + " / " + all.llmRetries(), "不含 Spring AI 传输层重试");
        row(out, "研究超时 / 评测程序错误 / 裁判失败", all.timeouts() + " / " + all.harnessErrors() + " / "
                + all.judgeFailures(), "");
        row(out, "裁判 Token（输入 / 输出）", all.judgePromptTokens() + " / " + all.judgeCompletionTokens(), "");

        groupTable(out, "按类别", summary.byCategory());
        groupTable(out, "按标签", summary.byTag());

        out.append("\n## 未通过主因\n\n");
        if (summary.primaryFailures().isEmpty()) out.append("全部通过。\n");
        else {
            out.append("| 主因 | 次数 |\n| --- | --- |\n");
            summary.primaryFailures().forEach((failure, count) ->
                    out.append("| ").append(failure).append(" | ").append(count).append(" |\n"));
        }

        out.append("\n## 逐题结果\n\n| 题目 | 次 | 路线 | 模式 | 执行状态 | 事实 | 结论（支持/判定） | 无引用/无效引用 "
                + "| 工具 | 模型调用 | Token | 耗时 | 结果 |\n| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- "
                + "| --- | --- | --- |\n");
        for (RunRecord record : records) {
            CaseScore score = record.score();
            RunOutcome outcome = record.outcome();
            out.append("| ").append(record.caseId()).append(" | ").append(record.repeat())
                    .append(" | ").append(outcome == null ? "-" : outcome.route())
                    .append(" | ").append(outcome == null ? "-" : outcome.researchMode())
                    .append(" | ").append(outcome == null ? "-" : outcome.executionStatus())
                    .append(" | ").append(score.coveredFacts()).append('/').append(score.requiredFacts())
                    .append(" | ").append(score.supportedClaims()).append('/').append(score.judgedClaims())
                    .append(" | ").append(score.uncitedClaims()).append('/').append(score.invalidCitations())
                    .append(" | ").append(record.trace().toolCalls())
                    .append(" | ").append(record.trace().llmCalls())
                    .append(" | ").append(record.trace().promptTokens() + record.trace().completionTokens())
                    .append(" | ").append(seconds(record.durationMillis()))
                    .append(" | ").append(score.pass() ? "通过" : "未通过（" + score.primaryFailure() + "）")
                    .append(" |\n");
        }

        out.append("\n## 未通过的题\n\n");
        List<RunRecord> failed = records.stream().filter(record -> !record.score().pass()).toList();
        if (failed.isEmpty()) out.append("无。\n");
        for (RunRecord record : failed) {
            out.append("- **").append(record.caseId()).append("** 第 ").append(record.repeat()).append(" 次：主因 ")
                    .append(record.score().primaryFailure()).append("；全部标签 ")
                    .append(String.join(", ", record.score().failures()));
            if (record.harnessError() != null) out.append("；错误：").append(oneLine(record.harnessError()));
            if (record.outcome() != null && !record.outcome().executionError().isBlank()) {
                out.append("；执行错误：").append(oneLine(record.outcome().executionError()));
            }
            if (record.judge() != null && !record.judge().summary().isBlank()) {
                out.append("；裁判：").append(oneLine(record.judge().summary()));
            }
            if (record.judge() != null && record.judge().hasError()) {
                out.append("；裁判错误：").append(oneLine(record.judge().error()));
            }
            out.append('\n');
            EvalCaseSet.EvalCase evalCase = cases.get(record.caseId());
            if (record.judge() != null && evalCase != null) {
                Map<String, String> statements = new HashMap<>();
                evalCase.requiredFacts().forEach(fact -> statements.put(fact.id(), fact.statement()));
                for (JudgeVerdict.FactVerdict fact : record.judge().facts()) {
                    if ("COVERED".equals(fact.verdict())) continue;
                    out.append("  - ").append(fact.id()).append(' ').append(fact.verdict()).append("：")
                            .append(statements.getOrDefault(fact.id(), "")).append("（")
                            .append(oneLine(fact.reason())).append("）\n");
                }
                for (JudgeVerdict.ClaimVerdict claim : record.judge().claims()) {
                    if ("SUPPORTED".equals(claim.verdict()) || record.outcome() == null
                            || claim.index() > record.outcome().claims().size()) continue;
                    out.append("  - 结论 ").append(claim.index()).append(' ').append(claim.verdict()).append("：")
                            .append(oneLine(record.outcome().claims().get(claim.index() - 1).text())).append("（")
                            .append(oneLine(claim.reason())).append("）\n");
                }
            }
            if (record.outcome() != null) {
                for (RunOutcome.FindingRecord finding : record.outcome().unresolved()) {
                    out.append("  - 未通过验收的任务 ").append(finding.taskId()).append(' ')
                            .append(finding.evidenceStatus()).append("（可读资料 ").append(finding.readableEvidence())
                            .append(" 条）：").append(oneLine(finding.evidenceGap())).append('\n');
                }
            }
        }
        out.append("\n## 说明\n\n");
        out.append("- 裁判与被测使用同一个模型，存在自评偏宽的可能；裁判只看回答原文和回答引用的资料，不联网。\n");
        out.append("- EVIDENCE_REJECTED、NO_EVIDENCE、MISSING_FACT 是缺事实时的启发式归因：有子任务找到可读资料却没通过验收记为 "
                + "EVIDENCE_REJECTED，研究路线没有任何来源记为 NO_EVIDENCE，其余记为 MISSING_FACT。\n");
        out.append("- 网页题的参考答案按标注日确定；最新版本类题目在标注日之后可能变化，题目中已写明更新版本的判定方式。\n");
        return out.toString();
    }

    /** 对比多个运行目录；第一列作为基线，列出其他列由不通过变为通过、由通过变为不通过的题。 */
    public static void writeComparison(List<Path> dirs, Path out, ObjectMapper mapper) {
        if (dirs.size() < 2) throw new IllegalArgumentException("对比至少需要两个运行目录");
        List<Column> columns = new ArrayList<>();
        Set<String> labels = new LinkedHashSet<>();
        for (Path dir : dirs) {
            RunRecord.RunInfo info = readRunInfo(dir, mapper)
                    .orElseThrow(() -> new IllegalStateException(dir + " 中没有 " + RUN_FILE));
            String label = labels.contains(info.variant()) ? info.variant() + "@" + info.runId() : info.variant();
            labels.add(label);
            columns.add(new Column(label, info, readResults(dir, mapper)));
        }
        List<Map<String, Object>> json = new ArrayList<>();
        for (Column column : columns) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("label", column.label());
            item.put("run", column.info());
            item.put("overall", EvalSummary.Metrics.of(column.records()));
            item.put("cases", column.perCase());
            json.add(item);
        }
        write(out.resolve(COMPARISON_JSON), pretty(json, mapper));
        write(out.resolve(COMPARISON_FILE), comparison(columns));
    }

    record Column(String label, RunRecord.RunInfo info, List<RunRecord> records) {
        Map<String, CaseResult> perCase() {
            Map<String, CaseResult> result = new LinkedHashMap<>();
            for (RunRecord record : records) {
                CaseResult current = result.getOrDefault(record.caseId(), new CaseResult(0, 0, 0, 0, List.of(), record.tags()));
                List<String> failures = new ArrayList<>(current.primaryFailures());
                if (!record.score().pass()) failures.add(record.score().primaryFailure());
                result.put(record.caseId(), new CaseResult(current.runs() + 1,
                        current.passed() + (record.score().pass() ? 1 : 0),
                        current.coveredFacts() + record.score().coveredFacts(),
                        current.requiredFacts() + record.score().requiredFacts(), failures, record.tags()));
            }
            return result;
        }
    }

    record CaseResult(int runs, int passed, int coveredFacts, int requiredFacts, List<String> primaryFailures,
            List<String> tags) {
        boolean allPassed() {
            return runs > 0 && passed == runs;
        }

        String cell() {
            if (runs == 0) return "-";
            String head = runs == 1 ? (passed == 1 ? "通过" : "未通过") : passed + "/" + runs + " 通过";
            String facts = "，事实 " + coveredFacts + "/" + requiredFacts;
            return primaryFailures.isEmpty() ? head + facts
                    : head + "（" + String.join("、", new LinkedHashSet<>(primaryFailures)) + "）" + facts;
        }
    }

    static String comparison(List<Column> columns) {
        StringBuilder out = new StringBuilder("# 评测对比\n\n");
        Set<String> fingerprints = columns.stream().map(column -> column.info().fingerprint())
                .collect(Collectors.toCollection(LinkedHashSet::new));
        if (fingerprints.size() > 1) out.append("> 注意：各运行的题集指纹不同，结果不能直接比较。\n\n");
        out.append("| 指标 |");
        columns.forEach(column -> out.append(' ').append(column.label()).append(" |"));
        out.append("\n| --- |").append(" --- |".repeat(columns.size())).append('\n');
        List<EvalSummary.Metrics> metrics = columns.stream().map(column -> EvalSummary.Metrics.of(column.records())).toList();
        compareRow(out, "运行编号", columns.stream().map(column -> column.info().runId()).toList());
        compareRow(out, "配置", columns.stream().map(column -> column.info().settings().entrySet().stream()
                .map(entry -> entry.getKey() + "=" + entry.getValue()).collect(Collectors.joining("<br>"))).toList());
        compareRow(out, "通过率", metrics.stream().map(m -> ratio(m.passed(), m.runs())).toList());
        compareRow(out, "执行完成率", metrics.stream().map(m -> ratio(m.completed(), m.runs())).toList());
        compareRow(out, "路线正确率", metrics.stream().map(m -> ratio(m.routeOk(), m.routeChecked())).toList());
        compareRow(out, "必要事实覆盖率", metrics.stream().map(m -> ratio(m.coveredFacts(), m.requiredFacts())).toList());
        compareRow(out, "矛盾事实", metrics.stream().map(m -> String.valueOf(m.contradictedFacts())).toList());
        compareRow(out, "结论忠实度（严格）", metrics.stream().map(m -> ratio(m.supportedClaims(), m.judgedClaims())).toList());
        compareRow(out, "无引用结论", metrics.stream().map(m -> ratio(m.uncitedClaims(), m.claims())).toList());
        compareRow(out, "无效引用编号", metrics.stream().map(m -> ratio(m.invalidCitations(), m.citedIds() + m.invalidCitations())).toList());
        compareRow(out, "应拒答题正确", metrics.stream().map(m -> ratio(m.abstentionOk(), m.abstentionCases())).toList());
        compareRow(out, "每题平均工具调用", metrics.stream().map(m -> average(m.toolCalls(), m.runs())).toList());
        compareRow(out, "每题平均模型调用", metrics.stream().map(m -> average(m.llmCalls(), m.runs())).toList());
        compareRow(out, "每题平均 Token", metrics.stream().map(m -> average(m.promptTokens() + m.completionTokens(), m.runs())).toList());
        compareRow(out, "耗时中位 / P90", metrics.stream().map(m -> seconds(m.medianMillis()) + " / " + seconds(m.p90Millis())).toList());

        List<Map<String, CaseResult>> perCase = columns.stream().map(Column::perCase).toList();
        Set<String> caseIds = new LinkedHashSet<>();
        perCase.forEach(map -> caseIds.addAll(map.keySet()));
        out.append("\n## 逐题\n\n| 题目 |");
        columns.forEach(column -> out.append(' ').append(column.label()).append(" |"));
        out.append("\n| --- |").append(" --- |".repeat(columns.size())).append('\n');
        for (String caseId : caseIds) {
            out.append("| ").append(caseId).append(" |");
            perCase.forEach(map -> out.append(' ').append(Optional.ofNullable(map.get(caseId))
                    .map(CaseResult::cell).orElse("-")).append(" |"));
            out.append('\n');
        }

        out.append("\n## 相对 ").append(columns.get(0).label()).append(" 的变化\n");
        for (int i = 1; i < columns.size(); i++) {
            List<String> fixed = new ArrayList<>();
            List<String> regressed = new ArrayList<>();
            for (String caseId : caseIds) {
                CaseResult before = perCase.get(0).get(caseId);
                CaseResult after = perCase.get(i).get(caseId);
                if (before == null || after == null) continue;
                if (!before.allPassed() && after.allPassed()) fixed.add(caseId);
                if (before.allPassed() && !after.allPassed()) regressed.add(caseId);
            }
            out.append("\n### ").append(columns.get(i).label()).append("\n\n")
                    .append("- 由未通过变为通过：").append(fixed.isEmpty() ? "无" : String.join(", ", fixed)).append('\n')
                    .append("- 由通过变为未通过：").append(regressed.isEmpty() ? "无" : String.join(", ", regressed)).append('\n');
        }

        List<String> badCases = caseIds.stream().filter(caseId -> perCase.stream()
                .map(map -> map.get(caseId)).anyMatch(result -> result != null && result.tags().contains("bad-case")))
                .toList();
        if (!badCases.isEmpty()) {
            out.append("\n## 坏例\n\n| 题目 |");
            columns.forEach(column -> out.append(' ').append(column.label()).append(" |"));
            out.append("\n| --- |").append(" --- |".repeat(columns.size())).append('\n');
            for (String caseId : badCases) {
                out.append("| ").append(caseId).append(" |");
                perCase.forEach(map -> out.append(' ').append(Optional.ofNullable(map.get(caseId))
                        .map(CaseResult::cell).orElse("-")).append(" |"));
                out.append('\n');
            }
        }
        return out.toString();
    }

    private static void groupTable(StringBuilder out, String title, Map<String, EvalSummary.Metrics> groups) {
        if (groups.isEmpty()) return;
        out.append("\n## ").append(title).append("\n\n| 分组 | 记录 | 通过 | 事实覆盖 | 忠实度（严格） | 平均工具调用 | 中位耗时 |\n")
                .append("| --- | --- | --- | --- | --- | --- | --- |\n");
        groups.forEach((name, m) -> out.append("| ").append(name).append(" | ").append(m.runs())
                .append(" | ").append(ratio(m.passed(), m.runs()))
                .append(" | ").append(ratio(m.coveredFacts(), m.requiredFacts()))
                .append(" | ").append(ratio(m.supportedClaims(), m.judgedClaims()))
                .append(" | ").append(average(m.toolCalls(), m.runs()))
                .append(" | ").append(seconds(m.medianMillis())).append(" |\n"));
    }

    private static void row(StringBuilder out, String name, String value, String note) {
        out.append("| ").append(name).append(" | ").append(value).append(" | ").append(note).append(" |\n");
    }

    private static void compareRow(StringBuilder out, String name, List<String> values) {
        out.append("| ").append(name).append(" |");
        values.forEach(value -> out.append(' ').append(value).append(" |"));
        out.append('\n');
    }

    static String ratio(long numerator, long denominator) {
        if (denominator == 0) return "-";
        return String.format(Locale.ROOT, "%d/%d（%.1f%%）", numerator, denominator, 100.0 * numerator / denominator);
    }

    static String average(long total, long count) {
        return count == 0 ? "-" : String.format(Locale.ROOT, "%.1f", (double) total / count);
    }

    static String seconds(long millis) {
        return String.format(Locale.ROOT, "%.0f s", millis / 1000.0);
    }

    private static String shortHash(String hash) {
        return hash == null || hash.length() < 12 ? String.valueOf(hash) : hash.substring(0, 12);
    }

    private static String oneLine(String text) {
        return text == null ? "" : text.replaceAll("\\s*\\R\\s*", " ").replace("|", "\\|").strip();
    }

    private static String pretty(Object value, ObjectMapper mapper) {
        try {
            return mapper.writerWithDefaultPrettyPrinter().writeValueAsString(value) + "\n";
        }
        catch (JsonProcessingException exception) {
            throw new IllegalStateException("无法序列化评测报告", exception);
        }
    }

    private static void write(Path file, String text) {
        try {
            if (file.getParent() != null) Files.createDirectories(file.getParent());
            Files.writeString(file, text, StandardCharsets.UTF_8);
        }
        catch (IOException exception) {
            throw new UncheckedIOException("无法写入 " + file, exception);
        }
    }
}
