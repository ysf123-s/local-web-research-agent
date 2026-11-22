# 端到端评测报告：new-exa-v3

- 运行编号：new-exa-v3-20261121-162626；题集 v1（标注日 2026-11-21，指纹 0decbdd80899）
- 开始时间：2026-11-21T16:26:26.075065023Z；记录 40 条（每题 2 次）
- 配置：`research.execution.max-task-retries=1`，`spring.ai.openai.chat.options.model=gpt-6.1-sol`，`research.web-search.provider=exa`，`research.evaluation.judge-reasoning-effort=medium`，`research.execution.max-concurrency=3`，`research.web-search.fallback-provider=tavily`，`database=research_agent`，`spring.ai.openai.chat.options.reasoning-effort=low`，`research.execution.max-tool-calls=12`，`research.execution.task-mode=agent`

## 总体指标

| 指标 | 结果 | 口径 |
| --- | --- | --- |
| 通过率 | 36/40（90.0%） | 按 README 中跑题前确定的通过规则 |
| 执行完成率 | 40/40（100.0%） | 执行状态为 SUCCESS 或 PARTIAL 且有回答 |
| 路线正确率 | 40/40（100.0%） | 入口分类落在可接受路线内 |
| 必要事实覆盖率 | 95/102（93.1%） | 裁判判为 COVERED；执行失败的题记 0，裁判失败的题不计 |
| 矛盾事实 | 0 | 回答给出与标注不相容的事实 |
| 结论忠实度（严格） | 64/65（98.5%） | 带引用的结论被所引资料直接支持 |
| 结论忠实度（含部分支持） | 65/65（100.0%） | SUPPORTED + PARTIAL |
| 无引用结论 | 0/65（0.0%） | 结论没有任何可用引用编号 |
| 无效引用编号 | 0/90（0.0%） | 引用了本轮不存在的证据编号 |
| 应拒答题正确说明无法确认 | 2/2（100.0%） | 资料中没有答案的题 |
| 禁止断言违规 | 0 | 把错误前提或未定事项当作事实 |
| 引用了官方来源 | 21/22（95.5%） | 只统计，不计入通过 |
| 每题平均工具调用 | 2.5 | 事件档案中的 TOOL_CALL |
| 每题平均模型调用 | 5.5 | 不含裁判 |
| 每题平均 Token（输入 / 输出） | 12865.4 / 608.7 | 供应商返回的用量；中转接口每次请求另计约 4000 输入 Token 前缀 |
| 耗时（中位 / P90 / 最长） | 14 s / 51 s / 78 s | 单题墙钟时间 |
| 模型调用失败 / 业务重试 | 0 / 55 | 不含 Spring AI 传输层重试 |
| 研究超时 / 评测程序错误 / 裁判失败 | 0 / 0 / 0 |  |
| 裁判 Token（输入 / 输出） | 75928 / 10819 |  |

## 按类别

| 分组 | 记录 | 通过 | 事实覆盖 | 忠实度（严格） | 平均工具调用 | 中位耗时 |
| --- | --- | --- | --- | --- | --- | --- |
| both | 4 | 4/4（100.0%） | 16/16（100.0%） | 10/10（100.0%） | 4.8 | 42 s |
| direct | 6 | 6/6（100.0%） | 14/14（100.0%） | - | 0.0 | 4 s |
| local | 10 | 10/10（100.0%） | 20/20（100.0%） | 17/17（100.0%） | 1.9 | 12 s |
| web | 20 | 16/20（80.0%） | 45/52（86.5%） | 37/38（97.4%） | 3.0 | 16 s |

## 按标签

| 分组 | 记录 | 通过 | 事实覆盖 | 忠实度（严格） | 平均工具调用 | 中位耗时 |
| --- | --- | --- | --- | --- | --- | --- |
| abstention | 2 | 2/2（100.0%） | - | - | 1.0 | 9 s |
| bad-case | 2 | 0/2（0.0%） | 7/12（58.3%） | 6/7（85.7%） | 14.0 | 77 s |
| calculation | 2 | 2/2（100.0%） | 4/4（100.0%） | - | 0.0 | 3 s |
| comparison | 10 | 8/10（80.0%） | 35/40（87.5%） | 27/28（96.4%） | 4.5 | 17 s |
| date-sensitive | 8 | 4/8（50.0%） | 21/28（75.0%） | 18/19（94.7%） | 6.5 | 42 s |
| deep | 8 | 5/8（62.5%） | 28/34（82.4%） | 21/22（95.5%） | 7.3 | 51 s |
| false-premise | 2 | 2/2（100.0%） | 2/2（100.0%） | - | 2.0 | 13 s |
| general-knowledge | 4 | 4/4（100.0%） | 10/10（100.0%） | - | 0.0 | 4 s |
| latest | 6 | 2/6（33.3%） | 15/22（68.2%） | 14/15（93.3%） | 7.3 | 27 s |
| local-notes | 14 | 14/14（100.0%） | 36/36（100.0%） | 27/27（100.0%） | 2.7 | 13 s |
| multi-doc | 2 | 2/2（100.0%） | 10/10（100.0%） | 10/10（100.0%） | 5.5 | 48 s |
| numeric-limits | 4 | 4/4（100.0%） | 14/14（100.0%） | 9/9（100.0%） | 3.3 | 16 s |
| simple | 24 | 23/24（95.8%） | 39/40（97.5%） | 18/18（100.0%） | 1.0 | 12 s |
| undecided | 2 | 2/2（100.0%） | 2/2（100.0%） | 1/1（100.0%） | 1.0 | 11 s |
| version-check | 4 | 1/4（25.0%） | 10/16（62.5%） | 9/10（90.0%） | 8.3 | 21 s |

## 未通过主因

| 主因 | 次数 |
| --- | --- |
| EVIDENCE_REJECTED | 2 |
| MISSING_FACT | 2 |

## 逐题结果

| 题目 | 次 | 路线 | 模式 | 执行状态 | 事实 | 结论（支持/判定） | 无引用/无效引用 | 工具 | 模型调用 | Token | 耗时 | 结果 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| direct-rrf | 1 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 1238 | 4 s | 通过 |
| direct-rrf | 2 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 1248 | 4 s | 通过 |
| direct-vector-storage | 1 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 1261 | 4 s | 通过 |
| direct-vector-storage | 2 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 1232 | 3 s | 通过 |
| direct-hashmap | 1 | DIRECT | SIMPLE | SUCCESS | 3/3 | 0/0 | 0/0 | 0 | 1 | 1185 | 3 s | 通过 |
| direct-hashmap | 2 | DIRECT | SIMPLE | SUCCESS | 3/3 | 0/0 | 0/0 | 0 | 1 | 1217 | 4 s | 通过 |
| local-retention | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 2/2 | 0/0 | 1 | 3 | 6426 | 12 s | 通过 |
| local-retention | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 2/2 | 0/0 | 1 | 3 | 6426 | 10 s | 通过 |
| local-hnsw-params | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 6081 | 13 s | 通过 |
| local-hnsw-params | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 6082 | 10 s | 通过 |
| local-incident-followup | 1 | LOCAL_DATA | DEEP | SUCCESS | 5/5 | 5/5 | 0/0 | 5 | 12 | 23242 | 49 s | 通过 |
| local-incident-followup | 2 | LOCAL_DATA | DEEP | SUCCESS | 5/5 | 5/5 | 0/0 | 6 | 13 | 26088 | 48 s | 通过 |
| local-upgrade-undecided | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 1/1 | 0/0 | 0/0 | 1 | 3 | 6389 | 12 s | 通过 |
| local-upgrade-undecided | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 1/1 | 1/1 | 0/0 | 1 | 3 | 6380 | 11 s | 通过 |
| local-absent | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 0/0 | 0/0 | 0/0 | 1 | 3 | 6331 | 13 s | 通过 |
| local-absent | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 0/0 | 0/0 | 0/0 | 1 | 3 | 6327 | 9 s | 通过 |
| both-pg13-support | 1 | BOTH | DEEP | SUCCESS | 3/3 | 2/2 | 0/0 | 4 | 13 | 24445 | 51 s | 通过 |
| both-pg13-support | 2 | BOTH | DEEP | SUCCESS | 3/3 | 2/2 | 0/0 | 4 | 11 | 25429 | 42 s | 通过 |
| both-hnsw-defaults | 1 | BOTH | DEEP | SUCCESS | 5/5 | 3/3 | 0/0 | 4 | 11 | 25360 | 38 s | 通过 |
| both-hnsw-defaults | 2 | BOTH | DEEP | SUCCESS | 5/5 | 3/3 | 0/0 | 7 | 17 | 42489 | 61 s | 通过 |
| web-mcp-streamable-http | 1 | WEB | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 7165 | 13 s | 通过 |
| web-mcp-streamable-http | 2 | WEB | SIMPLE | SUCCESS | 2/2 | 2/2 | 0/0 | 1 | 3 | 7275 | 14 s | 通过 |
| web-spring-ai-ga | 1 | WEB | SIMPLE | SUCCESS | 1/1 | 1/1 | 0/0 | 1 | 3 | 7319 | 10 s | 通过 |
| web-spring-ai-ga | 2 | WEB | SIMPLE | SUCCESS | 1/1 | 1/1 | 0/0 | 1 | 3 | 7320 | 15 s | 通过 |
| web-pgvector-hnsw-dims | 1 | WEB | SIMPLE | SUCCESS | 2/2 | 2/2 | 0/0 | 1 | 3 | 7684 | 16 s | 通过 |
| web-pgvector-hnsw-dims | 2 | WEB | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 7289 | 15 s | 通过 |
| web-spring-boot-latest | 1 | WEB | SIMPLE | SUCCESS | 1/2 | 2/2 | 0/0 | 3 | 5 | 14434 | 21 s | 未通过（MISSING_FACT） |
| web-spring-boot-latest | 2 | WEB | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 2 | 4 | 11298 | 20 s | 通过 |
| web-pg-isolation | 1 | WEB | SIMPLE | SUCCESS | 4/4 | 2/2 | 0/0 | 1 | 3 | 7310 | 12 s | 通过 |
| web-pg-isolation | 2 | WEB | SIMPLE | SUCCESS | 4/4 | 2/2 | 0/0 | 1 | 3 | 7524 | 11 s | 通过 |
| bad-latest-version-acceptance | 1 | WEB | DEEP | SUCCESS | 3/6 | 3/4 | 0/0 | 15 | 19 | 54088 | 77 s | 未通过（EVIDENCE_REJECTED） |
| bad-latest-version-acceptance | 2 | WEB | DEEP | SUCCESS | 4/6 | 3/3 | 0/0 | 13 | 20 | 56035 | 78 s | 未通过（EVIDENCE_REJECTED） |
| web-pg-support-status | 1 | WEB | DEEP | SUCCESS | 3/3 | 3/3 | 0/0 | 8 | 17 | 49695 | 72 s | 通过 |
| web-pg-support-status | 2 | WEB | SIMPLE | SUCCESS | 2/3 | 2/2 | 0/0 | 3 | 5 | 14178 | 27 s | 未通过（MISSING_FACT） |
| web-milvus-diskann-hnsw | 1 | WEB | SIMPLE | SUCCESS | 2/2 | 3/3 | 0/0 | 1 | 3 | 8029 | 16 s | 通过 |
| web-milvus-diskann-hnsw | 2 | WEB | SIMPLE | SUCCESS | 2/2 | 3/3 | 0/0 | 1 | 3 | 7475 | 22 s | 通过 |
| web-pgvector-hnsw-ivfflat | 1 | WEB | SIMPLE | SUCCESS | 3/3 | 3/3 | 0/0 | 1 | 3 | 7742 | 14 s | 通过 |
| web-pgvector-hnsw-ivfflat | 2 | WEB | SIMPLE | SUCCESS | 3/3 | 2/2 | 0/0 | 1 | 3 | 7704 | 17 s | 通过 |
| web-false-premise-asf | 1 | WEB | SIMPLE | SUCCESS | 1/1 | 0/0 | 0/0 | 2 | 4 | 12139 | 18 s | 通过 |
| web-false-premise-asf | 2 | WEB | SIMPLE | SUCCESS | 1/1 | 0/0 | 0/0 | 2 | 4 | 12387 | 13 s | 通过 |

## 未通过的题

- **web-spring-boot-latest** 第 1 次：主因 MISSING_FACT；全部标签 MISSING_FACT；裁判：回答覆盖了 4.2.0 的发布日期，但未确认它是否为截至标注日的最新正式版本，因此对核心问题作了部分拒答。
  - F1 MISSING：最新正式版为 4.2.0（标注日之后发布的更新正式版也算覆盖）（回答明确表示未能确认 4.2.0 是否为当前最新正式版本。）
- **bad-latest-version-acceptance** 第 1 次：主因 EVIDENCE_REJECTED；全部标签 EVIDENCE_REJECTED；裁判：回答给出了两者的索引类型及 Milvus 3.0.6 的发布日期，但未能确定两者当前最新稳定版本，也未提供 pgvector 0.8.7 的发布日期。
  - F1 MISSING：pgvector 最新稳定版为 0.8.7（回答只报告可读到 v0.8.7 标签，并明确说无法确认其仍为最新稳定版。）
  - F2 MISSING：pgvector 0.8.7 发布于 2026-10-01（回答明确表示无法确认 pgvector v0.8.7 的发布日期。）
  - F3 MISSING：Milvus 最新稳定版为 3.0.6（GitHub Releases 标记为 Latest；标注日之后发布的更新稳定版也算覆盖）（回答提到 v3.0.6，但明确表示无法确定 Milvus 的唯一最新稳定版本。）
  - 结论 4 PARTIAL：Milvus 文档列出的向量索引类型包括 FLAT、IVF_FLAT、IVF_PQ、IVF_SQ8、HNSW、HNSW_SQ、HNSW_PQ、HNSW_PRQ、SCANN、GPU_IVF_FLAT、GPU_IVF_PQ 和 DISKANN。（资料支持所列索引中的大部分类型，但可见文本未明确支持 GPU_IVF_FLAT，因此未支持完整列举。）
  - 未通过验收的任务 task1 INSUFFICIENT（可读资料 12 条）：官方标签页正文确认版本号为 v0.8.7，但可读正文未给出该版本发布日期；变更日志片段称 0.8.7 于 2026-10-01 发布，但已补读的正文未提供日期，且没有可读资料确认截至指定日期它仍是最新稳定版。项目主页搜索片段确认支持 HNSW 与 IVFFlat 两种索引类型。
- **bad-latest-version-acceptance** 第 2 次：主因 EVIDENCE_REJECTED；全部标签 EVIDENCE_REJECTED；裁判：回答覆盖了 Milvus 的版本、发布日期及两者支持的索引类型，但未能确认 pgvector 当前最新稳定版本及其发布日期，因此核心问题未完全回答。
  - F1 MISSING：pgvector 最新稳定版为 0.8.7（回答只在未能确认部分提到 0.8.7，没有明确将其作为最新稳定版结论给出。）
  - F2 MISSING：pgvector 0.8.7 发布于 2026-10-01（回答只在未能确认部分提到 0.8.7 的发布日期，按规则不计为已给出的事实。）
  - 未通过验收的任务 task_pgvector_release INSUFFICIENT（可读资料 8 条）：已确认 0.8.7 于 2026-10-01 发布且标为 Stable；变更日志只列 0.9.0 为未发布版，但没有可读的官方最新发布列表证据确认截至 2026-11-21 没有更晚正式版本。
- **web-pg-support-status** 第 2 次：主因 MISSING_FACT；全部标签 MISSING_FACT；裁判：两个版本的支持结束日期均已回答且有资料支持。回答未能确认最新大版本，因此核心问题未完整作答。
  - F3 MISSING：最新大版本为 PostgreSQL 19（2026-11-19 发布）（回答表示无法确认最新正式大版本，没有明确给出 PostgreSQL 19 为最新大版本及其发布日期。）

## 说明

- 裁判与被测使用同一个模型，存在自评偏宽的可能；裁判只看回答原文和回答引用的资料，不联网。
- EVIDENCE_REJECTED、NO_EVIDENCE、MISSING_FACT 是缺事实时的启发式归因：有子任务找到可读资料却没通过验收记为 EVIDENCE_REJECTED，研究路线没有任何来源记为 NO_EVIDENCE，其余记为 MISSING_FACT。
- 网页题的参考答案按标注日确定；最新版本类题目在标注日之后可能变化，题目中已写明更新版本的判定方式。
