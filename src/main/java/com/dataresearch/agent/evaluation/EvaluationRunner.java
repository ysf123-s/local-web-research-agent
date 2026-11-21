package com.dataresearch.agent.evaluation;

import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.service.ResearchService;
import com.dataresearch.agent.service.VectorDocumentService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 一次性评测进程的入口：research.evaluation.enabled=true 时，应用启动完成后执行评测，结束后退出。
 * 评测与在线服务使用同一个 Spring 上下文和 ResearchService，测的就是线上代码路径；
 * 部署时应单独起进程、用独立数据库，避免评测会话和评测资料混入用户数据（见 docs/evaluation/agent/README.md）。
 */
@Component
@ConditionalOnProperty(prefix = "research.evaluation", name = "enabled", havingValue = "true")
public class EvaluationRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(EvaluationRunner.class);
    /** 写入 run.json 的配置；不含接口地址和凭据。 */
    private static final List<String> SNAPSHOT_KEYS = List.of(
            "research.execution.task-mode",
            "spring.ai.openai.chat.options.model",
            "spring.ai.openai.chat.options.reasoning-effort",
            "research.execution.max-tool-calls",
            "research.execution.max-concurrency",
            "research.execution.max-task-retries",
            "research.agent.max-steps",
            "research.agent.max-pages-per-task",
            "research.web-search.provider",
            "research.web-search.fallback-provider");

    private final EvaluationProperties properties;
    private final ResearchService research;
    private final ConversationEventStore events;
    private final VectorDocumentService documents;
    private final ChatClient.Builder chatClientBuilder;
    private final ObjectMapper mapper;
    private final Environment environment;
    private final ConfigurableApplicationContext context;

    public EvaluationRunner(EvaluationProperties properties, ResearchService research, ConversationEventStore events,
            VectorDocumentService documents, ChatClient.Builder chatClientBuilder, ObjectMapper mapper,
            Environment environment, ConfigurableApplicationContext context) {
        this.properties = properties;
        this.research = research;
        this.events = events;
        this.documents = documents;
        this.chatClientBuilder = chatClientBuilder;
        this.mapper = mapper;
        this.environment = environment;
        this.context = context;
    }

    @Override
    public void run(ApplicationArguments args) {
        int code = 0;
        try {
            execute();
        }
        catch (RuntimeException exception) {
            log.error("评测失败: {}", exception.getMessage(), exception);
            code = 1;
        }
        if (properties.isExitOnFinish()) {
            int status = code;
            System.exit(SpringApplication.exit(context, () -> status));
        }
    }

    void execute() {
        String command = properties.getCommand().trim().toLowerCase(Locale.ROOT);
        if (properties.getOutputDir().isBlank()) throw new IllegalArgumentException("需要 research.evaluation.output-dir");
        Path out = Path.of(properties.getOutputDir());
        if ("compare".equals(command)) {
            EvalReports.writeComparison(properties.getCompareDirs().stream().map(Path::of).toList(), out, mapper);
            log.info("评测对比已写入 {}", out.resolve(EvalReports.COMPARISON_FILE));
            return;
        }
        if (!"run".equals(command) && !"rejudge".equals(command)) {
            throw new IllegalArgumentException("未知的评测命令: " + command + "（run、rejudge 或 compare）");
        }
        EvalCases.Loaded cases = EvalCases.load(properties.getCasesLocation(), mapper, properties.isAllowUnfrozen());
        String variant = properties.getVariant().isBlank()
                ? environment.getProperty("research.execution.task-mode", "pipeline") + "-"
                        + environment.getProperty("spring.ai.openai.chat.options.reasoning-effort", "default")
                : properties.getVariant();
        Map<String, String> snapshot = new LinkedHashMap<>();
        for (String key : SNAPSHOT_KEYS) {
            String value = environment.getProperty(key);
            if (value != null) snapshot.put(key, value);
        }
        snapshot.put("research.evaluation.judge-reasoning-effort", properties.getJudgeReasoningEffort());
        // 只记库名，确认评测用的是独立数据库，不记录地址。
        String url = environment.getProperty("spring.datasource.url", "");
        if (!url.isBlank()) snapshot.put("database", url.replaceAll("^.*/", "").replaceAll("\\?.*$", ""));
        var settings = new EvaluationSession.Settings(properties.getRunId(), variant, properties.getRepeats(),
                properties.getCases(), properties.getCaseTimeout(), properties.isIngestCorpus(), snapshot);
        var judge = new ModelAnswerJudge(chatClientBuilder, mapper, properties.getJudgeReasoningEffort(),
                properties.getJudgeMaxAttempts());
        try (var executor = new ResearchCaseExecutor(research, events, properties.getStopGrace())) {
            var session = new EvaluationSession(cases, settings, executor, judge,
                    (sourceId, content) -> documents.index(sourceId, "LOCAL", content), mapper, Clock.systemUTC());
            EvalSummary summary = "run".equals(command) ? session.run(out) : session.rejudge(out);
            EvalSummary.Metrics all = summary.overall();
            log.info("评测完成：通过 {}，事实覆盖 {}，结论忠实度 {}；报告 {}",
                    EvalReports.ratio(all.passed(), all.runs()),
                    EvalReports.ratio(all.coveredFacts(), all.requiredFacts()),
                    EvalReports.ratio(all.supportedClaims(), all.judgedClaims()), out.resolve(EvalReports.REPORT_FILE));
        }
    }
}
