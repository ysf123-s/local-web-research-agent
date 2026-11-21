package com.dataresearch.agent.service;

import com.dataresearch.agent.Node.ResearchPlanNode.ResearchTask;
import com.dataresearch.agent.service.ResearchTaskScheduler.ResearchFinding;
import com.dataresearch.agent.service.ResearchTaskScheduler.TaskRepair;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.dataresearch.agent.mapper.ResearchTaskProgressMapper;
import org.jsoup.Progress;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Optional;

/** 保存任务级进度记录，与研究图的节点级 Checkpoint（保存点）分开。 */
@Component
public final class ResearchTaskProgressStore {
    private final ResearchTaskProgressMapper progressMapper;
    private final ObjectMapper mapper;

    public ResearchTaskProgressStore(ResearchTaskProgressMapper progressMapper, ObjectMapper mapper) {
        this.progressMapper = progressMapper;
        this.mapper = mapper;
    }

    // 数据库有记录就取，没有就加
    public Progress open(String threadId, String turnId, String phase, List<ResearchTask> tasks,
                         List<ResearchFinding> previous, List<TaskRepair> repairs, int toolLimit, int retryLimit) {
        try {
            // 1. 先去 PostgreSQL 的 research_task_progress 表里查
            List<String> rows = progressMapper.find(threadId, turnId, phase);
            if (!rows.isEmpty()) {
                Progress saved = mapper.readValue(rows.get(0), Progress.class);
                if (!saved.tasks().equals(tasks) || !saved.previous().equals(previous)
                        || !saved.repairs().equals(repairs)) {
                    throw new IllegalStateException("任务保存进度与原计划/修复阶段不一致");
                }
                return saved;
            }
            Progress progress = Progress.empty(tasks, previous, repairs, toolLimit, retryLimit);
            save(threadId, turnId, phase, progress);
            return progress;
        }
        catch (Exception exception) {
            throw new PersistenceFailure("无法读取任务进度", exception);
        }
    }

    public void save(String threadId, String turnId, String phase, Progress progress) {
        try {
            progressMapper.save(threadId, turnId, phase, mapper.writeValueAsString(progress));
        }
        catch (Exception exception) {
            // 异常必须继续向上传递，跳过节点通常的失败后回答逻辑，以保留原 Checkpoint。
            throw new PersistenceFailure("无法保存任务进度", exception);
        }
    }

    public Calls calls(String threadId, String turnId) {
        try {
            Map<String, Counts> tasks = new LinkedHashMap<>();
            int total = 0;
            for (var row : progressMapper.calls(threadId, turnId)) {
                // 读取随程序发布的研究技巧不访问外部服务，不占用工具额度。
                if (TaskToolbox.READ_SKILL.equals(row.toolName())) continue;
                int count = row.calls();
                total += count;
                String id = row.taskId();
                if (id == null) continue;
                Counts old = tasks.getOrDefault(id.trim(), new Counts(0, 0, 0));
                String tool = row.toolName();
                tasks.put(id.trim(), new Counts(
                        old.local() + ("local_hybrid_retrieval".equals(tool) ? count : 0),
                        old.web() + ("ai_web_search".equals(tool) ? count : 0),
                        old.pages() + ("web_source_check".equals(tool) ? count : 0)));
            }
            return new Calls(total, tasks);
        }
        catch (RuntimeException exception) {
            throw new PersistenceFailure("无法读取已用工具预算", exception);
        }
    }

    public Map<String, Object> status(String threadId, String turnId) {
        List<Map<String, Object>> phases = progressMapper.phases(threadId, turnId).stream().map(row -> {
            try {
                Progress p = mapper.readValue(row.payload(), Progress.class);
                return Map.<String, Object>of("phase", row.phase(),
                        "saved_task_ids", List.copyOf(p.completed().keySet()),
                        "tool_call_limit", p.toolLimit(), "retry_started_task_ids", List.copyOf(p.retriesStarted()));
            }
            catch (JsonProcessingException exception) {
                throw new PersistenceFailure("无法读取任务进度状态", exception);
            }
        }).toList();
        return Map.of("task_progress", phases, "tool_call_count", calls(threadId, turnId).total());
    }

    public Optional<Limits> initialLimits(String threadId, String turnId) {
        try {
            return progressMapper.initialLimits(threadId, turnId).stream().findFirst();
        }
        catch (RuntimeException exception) { throw new PersistenceFailure("无法读取原轮预算上限", exception); }
    }

    public record Counts(int local, int web, int pages) { }
    public record Calls(int total, Map<String, Counts> tasks) { }
    public record Limits(int tool, int retry) { }

    /**
     *
     * @param tasks                 任务规划总蓝图
     * @param previous              任务规划总蓝图
     * @param repairs               那个子任务出问题了的清单
     * @param toolLimit             工具调用总红线（默认 12）
     * @param retryLimit            单任务重试上限（默认 1）
     * @param completed             已彻底完工且验收通过的成果库。
     * @param raw                   原始检索结果暂存区。
     * @param queries               记录每个子任务当前实际拿去发给搜索引擎的 Query 文本。
     *
     * 关于重试的
     * @param retryBases            重试前的原始成果基底。
     * @param retryResults          重试搜出来的新成果。
     * @param retriesStarted        已消耗重试指标的任务 ID 集合。
     * @param sourceChecksStarted   已发起网页正文深度爬取的任务 ID 集合。
     */
    public record Progress(List<ResearchTask> tasks, List<ResearchFinding> previous, List<TaskRepair> repairs,
            int toolLimit, int retryLimit, Map<String, ResearchFinding> completed,
            Map<String, ResearchFinding> raw, Map<String, String> queries,
            Map<String, ResearchFinding> retryBases, Map<String, ResearchFinding> retryResults,
            Set<String> retriesStarted, Set<String> sourceChecksStarted) {
        public Progress {
            tasks = List.copyOf(tasks);
            previous = List.copyOf(previous);
            repairs = List.copyOf(repairs);
            completed = new LinkedHashMap<>(completed);
            raw = new LinkedHashMap<>(raw);
            queries = new LinkedHashMap<>(queries);
            retryBases = new LinkedHashMap<>(retryBases);
            retryResults = new LinkedHashMap<>(retryResults);
            retriesStarted = new LinkedHashSet<>(retriesStarted);
            sourceChecksStarted = new LinkedHashSet<>(sourceChecksStarted);
        }

        public static Progress empty(List<ResearchTask> tasks, List<ResearchFinding> previous,
                List<TaskRepair> repairs, int toolLimit, int retryLimit) {
            return new Progress(tasks, previous, repairs, toolLimit, retryLimit,
                    Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Set.of(), Set.of());
        }
    }

    public static final class PersistenceFailure extends RuntimeException {
        public PersistenceFailure(String message, Throwable cause) { super(message, cause); }
    }
}
