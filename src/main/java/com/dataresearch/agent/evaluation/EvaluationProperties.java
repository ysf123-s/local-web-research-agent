package com.dataresearch.agent.evaluation;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * 端到端评测的运行参数，只在一次性评测进程里通过命令行设置；enabled 默认 false，正常运行的后端不受影响。
 * command：run 执行并打分，rejudge 只重新打分，compare 对比多个输出目录。
 */
@Component
@ConfigurationProperties(prefix = "research.evaluation")
public class EvaluationProperties {

    private boolean enabled;
    private String command = "run";
    private String casesLocation = EvalCases.DEFAULT_LOCATION;
    private String outputDir = "";
    /** 结果中的变体名，例如 agent-low；为空时按 task-mode 与 reasoning-effort 生成。 */
    private String variant = "";
    /** 为空时按变体名加 UTC 时间生成；续跑时沿用输出目录里的编号。 */
    private String runId = "";
    /** 只跑这些题；为空表示全部。 */
    private List<String> cases = new ArrayList<>();
    private int repeats = 1;
    private Duration caseTimeout = Duration.ofMinutes(20);
    private Duration stopGrace = Duration.ofMinutes(3);
    private boolean ingestCorpus = true;
    private boolean allowUnfrozen;
    /** 裁判的推理强度；为空时沿用聊天模型的默认配置。 */
    private String judgeReasoningEffort = "medium";
    private int judgeMaxAttempts = 2;
    private List<String> compareDirs = new ArrayList<>();
    /** 结束后退出进程；只在测试中关闭。 */
    private boolean exitOnFinish = true;

    public boolean isEnabled() { return enabled; }

    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public String getCommand() { return command; }

    public void setCommand(String command) { this.command = command; }

    public String getCasesLocation() { return casesLocation; }

    public void setCasesLocation(String casesLocation) { this.casesLocation = casesLocation; }

    public String getOutputDir() { return outputDir; }

    public void setOutputDir(String outputDir) { this.outputDir = outputDir; }

    public String getVariant() { return variant; }

    public void setVariant(String variant) { this.variant = variant; }

    public String getRunId() { return runId; }

    public void setRunId(String runId) { this.runId = runId; }

    public List<String> getCases() { return cases; }

    public void setCases(List<String> cases) { this.cases = cases; }

    public int getRepeats() { return repeats; }

    public void setRepeats(int repeats) { this.repeats = repeats; }

    public Duration getCaseTimeout() { return caseTimeout; }

    public void setCaseTimeout(Duration caseTimeout) { this.caseTimeout = caseTimeout; }

    public Duration getStopGrace() { return stopGrace; }

    public void setStopGrace(Duration stopGrace) { this.stopGrace = stopGrace; }

    public boolean isIngestCorpus() { return ingestCorpus; }

    public void setIngestCorpus(boolean ingestCorpus) { this.ingestCorpus = ingestCorpus; }

    public boolean isAllowUnfrozen() { return allowUnfrozen; }

    public void setAllowUnfrozen(boolean allowUnfrozen) { this.allowUnfrozen = allowUnfrozen; }

    public String getJudgeReasoningEffort() { return judgeReasoningEffort; }

    public void setJudgeReasoningEffort(String judgeReasoningEffort) { this.judgeReasoningEffort = judgeReasoningEffort; }

    public int getJudgeMaxAttempts() { return judgeMaxAttempts; }

    public void setJudgeMaxAttempts(int judgeMaxAttempts) { this.judgeMaxAttempts = judgeMaxAttempts; }

    public List<String> getCompareDirs() { return compareDirs; }

    public void setCompareDirs(List<String> compareDirs) { this.compareDirs = compareDirs; }

    public boolean isExitOnFinish() { return exitOnFinish; }

    public void setExitOnFinish(boolean exitOnFinish) { this.exitOnFinish = exitOnFinish; }
}
