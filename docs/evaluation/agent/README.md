# 端到端回答质量评测

用同一份冻结题集，测完整研究链路（入口分类 → 检索/研究 → 证据验收 → 最终回答与引用）的回答质量，并比较不同配置。检索排序的评测见上级目录的检索质量对照，二者互不替代。

## 题集

题集、本地资料和冻结清单在 `src/main/resources/evaluation/agent/`，随应用 JAR 一起打包，评测进程直接读取包内的同一份文件。

- `cases.json`：20 道题，标注日 2026-11-21。每题写明可接受的路线、能用“是/否”判断的必要事实、不允许断言的内容，以及资料里没有答案、应说明无法确认的题。
- `corpus/`：3 份虚构的内部资料（消息队列 NovaQueue 的运维手册、故障复盘、架构评审纪要）。本地题的答案只能来自这些资料，网页上查不到，用来区分“从本地资料作答”和“凭模型记忆作答”。
- `manifest.json`：上述文件的 SHA-256（UTF-8、去 BOM、换行统一为 LF）。评测启动时逐一核对，不一致就拒绝运行；改题必须重新冻结并说明原因，改题前后的结果不能直接比较。单元测试也会核对包内题集与清单一致。

| 类别 | 题数 | 覆盖内容 |
| --- | --- | --- |
| direct | 3 | 通用知识、计算，应直接回答，不检索 |
| local | 5 | 单份资料取值、两份资料合并、资料写明“尚未确定”、资料中没有答案（应说明无法确认） |
| both | 2 | 本地取值 + 官方文档对照 |
| web | 10 | 官方文档事实、数值上限、两项对比、最新版本、错误前提 |

共 51 条必要事实。标签：`date-sensitive`（4 题，答案取决于今天的日期，包括标注日前两天刚发布的版本；其中 3 题同时标 `latest`，问最新版本）、`comparison`、`numeric-limits`、`abstention`、`false-premise`、`bad-case`。

网页题的参考答案由标注人在标注日查阅官方来源确认（PostgreSQL 版本政策页、pgvector README 与 CHANGELOG、Milvus 文档与 GitHub Releases、spring.io 博客、MCP 规范）。最新版本类题目在标注日之后可能变化，事实描述里写明了更新版本的判定方式。

### 坏例

`bad-latest-version-acceptance` 原样保留 2026-11-20 服务器冒烟的问题：“分别查一下 pgvector 和 Milvus 当前最新稳定版本的版本号和发布日期，并对比两者支持的向量索引类型”。当时两个子任务都没通过验收，回答只给出“未能确认”：

1. 验收要求证明“截至今天仍是最新”，GitHub Releases 标着 Latest 也不接受。
2. 一个子任务同时要版本、日期和索引类型，缺一项就整体判为证据不足；只有通过验收的子任务的资料会进入最终回答，所以 pgvector 官方 README 已确认的 HNSW、IVFFlat 也被丢掉。

2026-11-21 复查服务器上保存的冒烟结果（只读）后，原因更具体：

- pgvector 子任务共收集 22 条网页资料，其中第 9 条是 `releases.atom` 发布订阅，写明 v0.8.7 于 2026-10-01 发布。验收每个任务只看前 4 条（已读正文优先，其余按收集顺序），而 agent 模式下执行器多轮检索，后面定向检索到的资料排在泛搜结果之后，验收没看到这一条；执行器结束时列出证据编号的说明也被丢弃。验收理由还写了“官方仓库片段列出 HNSW 和 IVFFlat，但未注明适用版本”。
- Milvus 子任务读到 GitHub Releases 页列出 3.0.6，但正文没有它的日期；搜索片段里标 Latest 的还是 3.0.5。这一项判为不足本身有道理，但索引类型已有官方资料确认，因为整体不足也没进回答。

修复（在基线 JAR 之后）：执行器结束说明里点名的证据排到任务资料最前；验收可以对未通过的任务列出确认了部分事实的资料（`confirmedEvidenceIds`），这些资料进入最终回答、缺口仍写入“未能确认”；验收提示词补充“当前最新”和“当前文档适用于当前版本”的判断规则。修复前后用同一题集各跑一次，对比这道题和其余题是否退步。

## 通过规则（跑题前确定）

一道题通过需同时满足：

1. 执行完成：状态为 SUCCESS 或 PARTIAL，且有回答；没有超时或评测程序错误。
2. 路线落在可接受路线内。
3. 裁判给出了有效判定。
4. 必要事实全部为 COVERED；应说明无法确认的题，裁判判定回答明确说明了无法确认。
5. 没有 CONTRADICTED 的事实，没有违反禁止断言。
6. 没有被所引资料判为 NOT_SUPPORTED 的结论（PARTIAL 不算失败，单独统计）。
7. 没有无效引用编号，没有无引用结论。

研究模式（SIMPLE/DEEP）和是否引用了官方来源只统计，不计入通过。

## 裁判

裁判是配置的聊天模型（`ModelAnswerJudge`，提示词 `prompts/evaluation-judge.txt`），推理强度默认 `medium`。每题一次调用，输入为题目标注、回答全文、带引用的结论，以及这些结论引用的资料原文（每条最多 3000 字）。输出：

- 每条必要事实：COVERED / MISSING / CONTRADICTED。只出现在“未能确认”里的事实算 MISSING。
- 每条带引用的结论：SUPPORTED / PARTIAL / NOT_SUPPORTED，只按所引资料判断，不用裁判自己的知识。
- 每条禁止断言是否被违反，以及回答是否明确说明了无法确认。

编号不全或取值非法时带校验错误重试一次，仍失败记为 JUDGE_FAILED，可用 `rejudge` 重判，不必重跑研究。

## 指标口径

| 指标 | 口径 |
| --- | --- |
| 通过率 | 按上面的规则 |
| 执行完成率 | 状态为 SUCCESS/PARTIAL 且有回答 |
| 路线正确率 | 入口分类落在可接受路线内 |
| 必要事实覆盖率 | COVERED / 必要事实总数；执行失败的题记 0 覆盖，裁判失败的题不计入分母 |
| 结论忠实度（严格 / 含部分支持） | SUPPORTED（+PARTIAL）/ 裁判判过的带引用结论 |
| 无引用结论、无效引用编号 | 来自回答组装时的引用检查，不依赖裁判 |
| 应拒答题正确率 | 应说明无法确认的题中，确实说明且没有违反禁止断言的比例 |
| 工具调用、模型调用、Token | 来自本轮事件档案（`TOOL_CALL`、`LLM_CALL`、`LLM_RESULT`）；Token 为供应商返回的用量，不含裁判 |
| 耗时 | 单题墙钟时间，报告中位数、P90（最近秩）和最长 |

未通过的题按执行链路先后取主因：HARNESS_ERROR → TIMEOUT → EXECUTION_FAILED → ROUTE_MISMATCH → JUDGE_FAILED → CONTRADICTED_FACT → FORBIDDEN_CLAIM → UNFAITHFUL_CLAIM → INVALID_CITATION → UNCITED_CLAIM → MISSED_ABSTENTION → EVIDENCE_REJECTED → NO_EVIDENCE → MISSING_FACT。缺事实时的三种归因是启发式的：有子任务找到可读资料却没通过验收记为 EVIDENCE_REJECTED；研究路线没有任何来源记为 NO_EVIDENCE；其余记为 MISSING_FACT。

## 运行

评测与在线服务使用同一个 Spring 上下文和 `ResearchService`，测的就是线上代码路径。`research.evaluation.enabled=true` 时，应用启动完成后执行评测，结束后退出；默认关闭，正常运行的后端不受影响。

在服务器上用一次性容器运行，与在线后端共用镜像和配置，另外指定：

- 独立的数据位置：评测会话不进入网页的历史列表，评测资料不混入用户的知识库。本项目服务器的 `pg_hba.conf` 只允许应用账号连接主库，所以用主库里单独的 schema：先建 `research_eval`（属主为应用账号），JDBC 地址加 `currentSchema=research_eval,public`，并设 `spring.ai.vectorstore.pgvector.schema-name=research_eval`。schema 必须先建好，否则 PostgreSQL 会把表建到 public。有权限时也可以用独立数据库（需启用 vector、hstore、uuid-ossp 扩展）。评测资料的 sourceId 固定以 `eval-` 开头，会话编号固定为 `eval-运行编号-题目-r次数`。
- `--server.port=0 --server.address=127.0.0.1`：主机网络下不占用在线后端的 8080 端口。

```bash
docker run --rm -d --name research-eval-agent-low --network host -u 1000:1000 -w /app \
  -e JAVA_TOOL_OPTIONS="-Xms128m -Xmx768m -Duser.home=/app" \
  -e SPRING_CONFIG_LOCATION=file:/app/config/application.yml \
  -e SPRING_DATASOURCE_URL="jdbc:postgresql://127.0.0.1:5432/research_agent?currentSchema=research_eval,public" \
  -v "$APP/agent.jar:/app/agent.jar:ro" \
  -v "$APP/config/application.yml:/app/config/application.yml:ro" \
  -v "$APP/config/database.yml:/app/.research-agent/database.yml:ro" \
  -v "$OUT:/eval" \
  local/research-agent-java:17 java -jar /app/agent.jar \
  --server.port=0 --server.address=127.0.0.1 \
  --spring.ai.vectorstore.pgvector.schema-name=research_eval \
  --research.evaluation.enabled=true --research.evaluation.output-dir=/eval/agent-low \
  --research.evaluation.variant=agent-low --research.execution.task-mode=agent
```

常用参数（前缀 `research.evaluation.`）：

| 参数 | 默认 | 说明 |
| --- | --- | --- |
| `command` | `run` | `run` 执行并打分；`rejudge` 只重新打分；`compare` 对比 `compare-dirs` 中的多个输出目录 |
| `output-dir` | 无 | 结果目录；中断后用同一目录重启即续跑，只补跑没有记录的题 |
| `variant` | task-mode-推理强度 | 结果中的变体名 |
| `cases` | 全部 | 只跑这些题，逗号分隔 |
| `repeats` | 1 | 每题重复次数 |
| `case-timeout` | 20m | 单题超时，超时后登记停止，记为 TIMEOUT |
| `judge-reasoning-effort` | medium | 裁判推理强度，留空沿用聊天模型默认 |

输出目录中：`run.json`（运行编号、题集指纹、配置快照，不含接口地址和凭据）、`results.jsonl`（逐题记录：回答、引用、被引资料原文、调用统计、裁判判定、得分）、`summary.json` 与 `report.md`（汇总、分组、失败主因、逐题结果）。`compare` 输出 `comparison.json` 与 `comparison.md`（指标对照、逐题对照、相对第一列由未通过变为通过和由通过变为未通过的题、坏例单列）。

## 计划的对比

| 变体 | JAR | 子任务模式 | 推理强度 | 用途 |
| --- | --- | --- | --- | --- |
| `agent-baseline` | 验收修复前（含评测程序） | agent | low | 坏例修复前的基线 |
| `agent-low` | 最终版本 | agent | low | 主结果 |
| `pipeline-low` | 最终版本 | pipeline | low | 与固定流水线对比 |
| `agent-medium`（可选） | 最终版本 | agent | medium | 推理强度对比 |

子任务模式只影响 DEEP 研究的子任务执行；DIRECT 和 SIMPLE 题在两种模式下走同一流程，它们的差异可作为同配置随机波动的参考。

## 结果（2026-11-21，服务器，每题 2 次）

运行 `20261121b`，4 个变体 × 20 题 × 2 次，共 160 次研究，04:28–05:47 UTC，约 78 分钟。原始数据见 [results-20261121](results-20261121/)（各变体的 `report.md`、`summary.json`、`results.jsonl` 与对比 `comparison.md`）。

| 指标 | agent-baseline（修复前） | agent-low（主结果） | pipeline-low | agent-medium |
| --- | --- | --- | --- | --- |
| 通过率 | 23/40（57.5%） | 27/40（67.5%） | 26/40（65.0%） | 30/40（75.0%） |
| 必要事实覆盖率 | 65/102（63.7%） | 73/102（71.6%） | 75/102（73.5%） | 85/102（83.3%） |
| 结论忠实度（严格 / 含部分支持） | 95.3% / 100% | 85.4% / 97.9% | 85.5% / 100% | 87.1% / 100% |
| 无引用结论 / 无效引用编号 | 1 / 0 | 2 / 0 | 1 / 0 | 0 / 0 |
| 路线正确率 | 100% | 100% | 100% | 97.5% |
| 每题平均模型调用 / 工具调用 | 5.3 / 2.5 | 5.0 / 2.3 | 3.7 / 1.8 | 6.6 / 3.1 |
| 每题 Token 中位数 | 19.1k | 24.0k | 11.2k | 12.5k |
| 耗时中位 / P90 | 16 s / 46 s | 13 s / 48 s | 14 s / 48 s | 23 s / 64 s |

验收修复只影响 DEEP 研究。按设计走 DEEP 的 4 道题（`local-incident-followup`、`both-pg13-support`、`both-hnsw-defaults`、坏例）共 8 次：通过 3/8 → 5/8，事实 20/38 → 26/38。

解读：

- 修复前后：总通过 +4 次、事实覆盖 +7.9 个百分点。但样本小，每次通过率的标准误约 8 个百分点，这个差距不足以算显著；DIRECT/SIMPLE 题两个版本几乎走同一流程（只差最终回答提示词里的一句），仍有 3 道题在两版之间结果完全相反且方向不一（web-mcp-streamable-http、web-pgvector-hnsw-dims 由 0/2 变 2/2，web-pgvector-hnsw-ivfflat 由 2/2 变 0/2），说明单题波动大。方向一致的证据主要来自上面的 DEEP 子集。
- 严格忠实度从 95.3% 降到 85%–87%，主要是 PARTIAL 增加（基线 2 条，其余变体 6–8 条）：部分确认后，回答会出现“已确认 A，但 B 未确认”这类组合结论，裁判判为部分支持。含部分支持的口径下，基线、pipeline-low、agent-medium 为 100%，agent-low 为 97.9%（1 条被判不支持）。
- 坏例仍未通过：事实从 0/12 升到 2/12（agent-low）、3/12（pipeline-low）、8/12（agent-medium）。剩余原因：Milvus 3.0.6 在两次运行里都没被检索到，搜索片段只给出 3.0.5 和过时的 Latest 标记；验收已确认的 pgvector 版本、日期和索引类型进入了最终回答的证据，但最终回答节点仍以“未证明截至今天仍是最新”“未注明适用版本”为由不下结论——新增的两条判断规则只加在任务验收提示词里，最终回答提示词还没有。
- agent 与 pipeline（同一 JAR，只差子任务模式）：通过 27 对 26、事实 73 对 75，质量没有可分辨的差别；agent 模式每题 Token 中位数约为 pipeline 的 2.1 倍，DEEP 题平均约 120k 对 31.5k Token（3.8 倍）。
- low 与 medium 推理强度：medium 通过 30/40、事实 83.3%，是四个变体里最高的；耗时中位数 13 s → 23 s。medium 的入口分类把更多题判为 DEEP（13 次对 6 次），质量提升有一部分来自这里。medium 有 1 次入口分类输出的 JSON 含非法转义而整轮失败（入口节点没有格式重试）。
- 各变体都失败的题：`web-spring-boot-latest`（标注日前两天刚发布，回答不敢认定最新）、`web-pg-support-status`（搜索结果仍写“最新是 18”，PostgreSQL 19 两天前才发布；只有 medium 答对）、`web-milvus-diskann-hnsw`（只拿到概览页）、`web-false-premise-asf`（只说“无法确认年份”，没有指出前提错误）。

首轮运行（`20261121`，每题 1 次）用于发现问题：部分确认被调用计数核对清空（见变更记录），修复后才跑了上面的第二轮；首轮数据只在本地过程记录中。

## 局限

- 裁判与被测是同一个模型，可能自评偏宽；裁判只看回答原文和所引资料，不联网核对。
- 题目和参考答案由助手依据官方来源标注，尚未经独立人工复核；20 道题样本小，每题一次运行时单题结果受模型随机性影响。
- 模型接口是中转服务，每次请求另计约 4000 输入 Token 的前缀，Token 只在同一接口的运行之间可比。
- 网页内容和搜索结果随时间变化，不同日期的运行即使代码相同，结果也可能不同。
