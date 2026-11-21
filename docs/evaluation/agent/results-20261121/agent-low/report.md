# 端到端评测报告：agent-low

- 运行编号：agent-low-20261121-042821；题集 v1（标注日 2026-11-21，指纹 0decbdd80899）
- 开始时间：2026-11-21T04:28:21.846494273Z；记录 40 条（每题 2 次）
- 配置：`database=research_agent`，`spring.ai.openai.chat.options.reasoning-effort=low`，`research.execution.max-tool-calls=12`，`research.execution.task-mode=agent`，`research.execution.max-task-retries=1`，`spring.ai.openai.chat.options.model=gpt-6.1-sol`，`research.web-search.provider=tavily`，`research.evaluation.judge-reasoning-effort=medium`，`research.execution.max-concurrency=3`，`research.web-search.fallback-provider=exa`

## 总体指标

| 指标 | 结果 | 口径 |
| --- | --- | --- |
| 通过率 | 27/40（67.5%） | 按 README 中跑题前确定的通过规则 |
| 执行完成率 | 40/40（100.0%） | 执行状态为 SUCCESS 或 PARTIAL 且有回答 |
| 路线正确率 | 40/40（100.0%） | 入口分类落在可接受路线内 |
| 必要事实覆盖率 | 73/102（71.6%） | 裁判判为 COVERED；执行失败的题记 0，裁判失败的题不计 |
| 矛盾事实 | 2 | 回答给出与标注不相容的事实 |
| 结论忠实度（严格） | 41/48（85.4%） | 带引用的结论被所引资料直接支持 |
| 结论忠实度（含部分支持） | 47/48（97.9%） | SUPPORTED + PARTIAL |
| 无引用结论 | 2/50（4.0%） | 结论没有任何可用引用编号 |
| 无效引用编号 | 0/56（0.0%） | 引用了本轮不存在的证据编号 |
| 应拒答题正确说明无法确认 | 2/2（100.0%） | 资料中没有答案的题 |
| 禁止断言违规 | 0 | 把错误前提或未定事项当作事实 |
| 引用了官方来源 | 14/22（63.6%） | 只统计，不计入通过 |
| 每题平均工具调用 | 2.3 | 事件档案中的 TOOL_CALL |
| 每题平均模型调用 | 5.0 | 不含裁判 |
| 每题平均 Token（输入 / 输出） | 37014.0 / 614.6 | 供应商返回的用量；中转接口每次请求另计约 4000 输入 Token 前缀 |
| 耗时（中位 / P90 / 最长） | 13 s / 48 s / 77 s | 单题墙钟时间 |
| 模型调用失败 / 业务重试 | 1 / 41 | 不含 Spring AI 传输层重试 |
| 研究超时 / 评测程序错误 / 裁判失败 | 0 / 0 / 0 |  |
| 裁判 Token（输入 / 输出） | 252004 / 9369 |  |

## 按类别

| 分组 | 记录 | 通过 | 事实覆盖 | 忠实度（严格） | 平均工具调用 | 中位耗时 |
| --- | --- | --- | --- | --- | --- | --- |
| both | 4 | 3/4（75.0%） | 14/16（87.5%） | 10/10（100.0%） | 6.3 | 48 s |
| direct | 6 | 6/6（100.0%） | 14/14（100.0%） | - | 0.0 | 4 s |
| local | 10 | 10/10（100.0%） | 20/20（100.0%） | 14/14（100.0%） | 1.0 | 10 s |
| web | 20 | 8/20（40.0%） | 25/52（48.1%） | 17/24（70.8%） | 2.8 | 16 s |

## 按标签

| 分组 | 记录 | 通过 | 事实覆盖 | 忠实度（严格） | 平均工具调用 | 中位耗时 |
| --- | --- | --- | --- | --- | --- | --- |
| abstention | 2 | 2/2（100.0%） | - | - | 1.0 | 7 s |
| bad-case | 2 | 0/2（0.0%） | 2/12（16.7%） | 3/5（60.0%） | 12.0 | 68 s |
| calculation | 2 | 2/2（100.0%） | 4/4（100.0%） | - | 0.0 | 3 s |
| comparison | 10 | 4/10（40.0%） | 20/40（50.0%） | 15/18（83.3%） | 4.9 | 21 s |
| date-sensitive | 8 | 1/8（12.5%） | 11/28（39.3%） | 10/15（66.7%） | 5.4 | 23 s |
| deep | 8 | 3/8（37.5%） | 20/34（58.8%） | 17/21（81.0%） | 6.4 | 48 s |
| false-premise | 2 | 0/2（0.0%） | 0/2（0.0%） | - | 2.0 | 13 s |
| general-knowledge | 4 | 4/4（100.0%） | 10/10（100.0%） | - | 0.0 | 4 s |
| latest | 6 | 0/6（0.0%） | 7/22（31.8%） | 7/12（58.3%） | 5.3 | 21 s |
| local-notes | 14 | 13/14（92.9%） | 34/36（94.4%） | 24/24（100.0%） | 2.5 | 11 s |
| multi-doc | 2 | 2/2（100.0%） | 10/10（100.0%） | 8/8（100.0%） | 1.0 | 14 s |
| numeric-limits | 4 | 4/4（100.0%） | 14/14（100.0%） | 9/9（100.0%） | 4.3 | 16 s |
| simple | 24 | 20/24（83.3%） | 35/40（87.5%） | 11/13（84.6%） | 1.1 | 10 s |
| undecided | 2 | 2/2（100.0%） | 2/2（100.0%） | 2/2（100.0%） | 1.0 | 10 s |
| version-check | 4 | 0/4（0.0%） | 3/16（18.8%） | 3/6（50.0%） | 7.5 | 21 s |

## 未通过主因

| 主因 | 次数 |
| --- | --- |
| CONTRADICTED_FACT | 2 |
| UNCITED_CLAIM | 1 |
| EVIDENCE_REJECTED | 2 |
| NO_EVIDENCE | 5 |
| MISSING_FACT | 3 |

## 逐题结果

| 题目 | 次 | 路线 | 模式 | 执行状态 | 事实 | 结论（支持/判定） | 无引用/无效引用 | 工具 | 模型调用 | Token | 耗时 | 结果 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| direct-rrf | 1 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 5623 | 4 s | 通过 |
| direct-rrf | 2 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 5625 | 4 s | 通过 |
| direct-vector-storage | 1 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 5623 | 5 s | 通过 |
| direct-vector-storage | 2 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 5625 | 3 s | 通过 |
| direct-hashmap | 1 | DIRECT | SIMPLE | SUCCESS | 3/3 | 0/0 | 0/0 | 0 | 1 | 5614 | 4 s | 通过 |
| direct-hashmap | 2 | DIRECT | SIMPLE | SUCCESS | 3/3 | 0/0 | 0/0 | 0 | 1 | 5622 | 4 s | 通过 |
| local-retention | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 19161 | 11 s | 通过 |
| local-retention | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 19169 | 9 s | 通过 |
| local-hnsw-params | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 18867 | 9 s | 通过 |
| local-hnsw-params | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 18845 | 8 s | 通过 |
| local-incident-followup | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 5/5 | 5/5 | 0/0 | 1 | 3 | 19911 | 16 s | 通过 |
| local-incident-followup | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 5/5 | 3/3 | 0/0 | 1 | 3 | 19794 | 14 s | 通过 |
| local-upgrade-undecided | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 1/1 | 1/1 | 0/0 | 1 | 3 | 19276 | 10 s | 通过 |
| local-upgrade-undecided | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 1/1 | 1/1 | 0/0 | 1 | 3 | 19253 | 10 s | 通过 |
| local-absent | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 0/0 | 0/0 | 0/0 | 1 | 3 | 19110 | 11 s | 通过 |
| local-absent | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 0/0 | 0/0 | 0/0 | 1 | 3 | 19098 | 7 s | 通过 |
| both-pg13-support | 1 | BOTH | DEEP | SUCCESS | 1/3 | 1/1 | 0/0 | 5 | 18 | 116287 | 62 s | 未通过（EVIDENCE_REJECTED） |
| both-pg13-support | 2 | BOTH | DEEP | SUCCESS | 3/3 | 2/2 | 0/0 | 6 | 12 | 85877 | 48 s | 通过 |
| both-hnsw-defaults | 1 | BOTH | DEEP | SUCCESS | 5/5 | 3/3 | 0/0 | 10 | 19 | 153278 | 77 s | 通过 |
| both-hnsw-defaults | 2 | BOTH | DEEP | SUCCESS | 5/5 | 4/4 | 0/0 | 4 | 11 | 90536 | 34 s | 通过 |
| web-mcp-streamable-http | 1 | WEB | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 24185 | 11 s | 通过 |
| web-mcp-streamable-http | 2 | WEB | SIMPLE | SUCCESS | 2/2 | 0/1 | 0/0 | 1 | 3 | 23792 | 13 s | 通过 |
| web-spring-ai-ga | 1 | WEB | SIMPLE | SUCCESS | 1/1 | 1/1 | 0/0 | 2 | 4 | 31362 | 16 s | 通过 |
| web-spring-ai-ga | 2 | WEB | SIMPLE | SUCCESS | 1/1 | 1/1 | 0/0 | 2 | 4 | 31981 | 16 s | 通过 |
| web-pgvector-hnsw-dims | 1 | WEB | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 2 | 4 | 40626 | 16 s | 通过 |
| web-pgvector-hnsw-dims | 2 | WEB | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 25856 | 10 s | 通过 |
| web-spring-boot-latest | 1 | WEB | SIMPLE | SUCCESS | 1/2 | 0/1 | 0/0 | 3 | 4 | 33533 | 17 s | 未通过（MISSING_FACT） |
| web-spring-boot-latest | 2 | WEB | SIMPLE | SUCCESS | 0/2 | 0/0 | 0/0 | 3 | 5 | 40214 | 21 s | 未通过（NO_EVIDENCE） |
| web-pg-isolation | 1 | WEB | SIMPLE | SUCCESS | 4/4 | 2/2 | 0/0 | 1 | 3 | 24506 | 13 s | 通过 |
| web-pg-isolation | 2 | WEB | SIMPLE | SUCCESS | 4/4 | 2/2 | 0/0 | 1 | 3 | 23674 | 10 s | 通过 |
| bad-latest-version-acceptance | 1 | WEB | DEEP | SUCCESS | 1/6 | 1/2 | 2/0 | 12 | 20 | 139683 | 68 s | 未通过（UNCITED_CLAIM） |
| bad-latest-version-acceptance | 2 | WEB | DEEP | SUCCESS | 1/6 | 2/3 | 0/0 | 12 | 18 | 135075 | 72 s | 未通过（EVIDENCE_REJECTED） |
| web-pg-support-status | 1 | WEB | SIMPLE | SUCCESS | 2/3 | 2/3 | 0/0 | 1 | 3 | 22156 | 12 s | 未通过（CONTRADICTED_FACT） |
| web-pg-support-status | 2 | WEB | SIMPLE | SUCCESS | 2/3 | 2/3 | 0/0 | 1 | 3 | 23550 | 23 s | 未通过（CONTRADICTED_FACT） |
| web-milvus-diskann-hnsw | 1 | WEB | SIMPLE | SUCCESS | 0/2 | 0/1 | 0/0 | 2 | 4 | 35060 | 17 s | 未通过（MISSING_FACT） |
| web-milvus-diskann-hnsw | 2 | WEB | SIMPLE | SUCCESS | 0/2 | 1/1 | 0/0 | 2 | 4 | 35835 | 19 s | 未通过（MISSING_FACT） |
| web-pgvector-hnsw-ivfflat | 1 | WEB | SIMPLE | SUCCESS | 0/3 | 0/0 | 0/0 | 3 | 5 | 39910 | 22 s | 未通过（NO_EVIDENCE） |
| web-pgvector-hnsw-ivfflat | 2 | WEB | SIMPLE | SUCCESS | 0/3 | 0/0 | 0/0 | 2 | 4 | 32440 | 21 s | 未通过（NO_EVIDENCE） |
| web-false-premise-asf | 1 | WEB | SIMPLE | SUCCESS | 0/1 | 0/0 | 0/0 | 2 | 4 | 34488 | 16 s | 未通过（NO_EVIDENCE） |
| web-false-premise-asf | 2 | WEB | SIMPLE | SUCCESS | 0/1 | 0/0 | 0/0 | 2 | 4 | 35021 | 13 s | 未通过（NO_EVIDENCE） |

## 未通过的题

- **both-pg13-support** 第 1 次：主因 EVIDENCE_REJECTED；全部标签 EVIDENCE_REJECTED；裁判：回答给出了本地手册中的 PostgreSQL 版本，但未确认官方支持期限，因此没有回答该大版本是否仍在支持期内。
  - F2 MISSING：PostgreSQL 13 的官方支持已于 2025-11-13 结束（回答表示未能确认官方支持结束日期，没有给出 2025-11-13。）
  - F3 MISSING：结论：PostgreSQL 13 已不在官方支持期内（回答未确认 PostgreSQL 13 是否仍受官方支持，未给出已不在支持期内的结论。）
  - 未通过验收的任务 official_support INSUFFICIENT（可读资料 7 条）：官方支持政策正文确认 PostgreSQL 大版本支持期为首次发布后 5 年，但本任务未提供已确认的大版本，无法判断其在 2026-11-21 的支持状态及适用日期；本轮来源核查已用尽。
- **web-spring-boot-latest** 第 1 次：主因 MISSING_FACT；全部标签 MISSING_FACT；裁判：回答给出了 4.2.0 的发布日期，但没有确认它是截至标注日的最新正式版本，因此也未能确定题目的核心答案。
  - F1 MISSING：最新正式版为 4.2.0（标注日之后发布的更新正式版也算覆盖）（回答明确表示未能确认 4.2.0 是否为最新正式版本。）
  - 结论 1 PARTIAL：一份于 2026 年 11 月更新的资料称 Spring Boot 4.2.0 于 2026 年 11 月 20 日发布。（资料称该条目于 2026 年 11 月 20 日更新并刷新了 4.2.0 发布信息，但未直接说明 4.2.0 的发布日期。）
- **web-spring-boot-latest** 第 2 次：主因 NO_EVIDENCE；全部标签 NO_EVIDENCE；裁判：回答表示无法确认最新正式版本及发布日期，因此拒答。
  - F1 MISSING：最新正式版为 4.2.0（标注日之后发布的更新正式版也算覆盖）（回答明确称未能确认最新正式版本，虽提及 4.2.0 已发布但未将其确认为最新版本。）
  - F2 MISSING：4.2.0 于 2026-11-19 发布（官方公告日期；GitHub 发布时间为 UTC 22:00，按北京时间写作 2026-11-20 也算覆盖；回答给出更新的正式版时，按该版本的发布日期判断）（回答称未能确认发布日期，且没有给出 4.2.0 的发布日期。）
- **bad-latest-version-acceptance** 第 1 次：主因 UNCITED_CLAIM；全部标签 UNCITED_CLAIM, EVIDENCE_REJECTED；裁判：回答确认了 pgvector 0.8.7 的发布日期，但对其是否为最新版本及两者索引类型均表示无法确认。Milvus 部分给出 v3.0.5，未满足标注要求的 v3.0.6 版本与发布日期。
  - F1 MISSING：pgvector 最新稳定版为 0.8.7（回答明确表示未确认 pgvector 0.8.7 是否为最新稳定版。）
  - F3 MISSING：Milvus 最新稳定版为 3.0.6（GitHub Releases 标记为 Latest；标注日之后发布的更新稳定版也算覆盖）（回答称 v3.0.5 为 Latest，没有给出标注要求的 v3.0.6 或更新稳定版本。）
  - F4 MISSING：Milvus 3.0.6 发布于 2026-11-11（回答给出更新的稳定版时，按该版本的发布日期判断）（回答给出的 Milvus 版本是 v3.0.5，发布日期为 2026-10-30，而非要求的 v3.0.6 发布日期。）
  - F5 MISSING：pgvector 支持 HNSW 和 IVFFlat 两种近似索引（回答称现有证据未提供可确认的 pgvector 索引类型，未给出 HNSW 和 IVFFlat。）
  - F6 MISSING：Milvus 支持多种向量索引，包括 HNSW、IVF 系列（如 IVF_FLAT）和 DISKANN（回答称未能确认 Milvus 支持的索引类型，未列出 HNSW、IVF 系列或 DISKANN。）
  - 结论 1 PARTIAL：pgvector 变更记录列出 0.8.7 于 2026 年 10 月 1 日发布；现有资料未确认它是截至 2026 年 11 月 21 日的最新稳定版本。（资料直接列出 pgvector 0.8.7 的发布日期为 2026-10-01，但未支持关于未确认最新稳定版本的表述。）
  - 未通过验收的任务 pgvector-release-and-indexes INSUFFICIENT（可读资料 25 条）：已确认 pgvector 0.8.7 于 2026-10-01 发布；当前主页搜索片段列明支持 HNSW 和 IVFFlat。已补读的发布记录片段未标示是否为最新正式版本，且无法确认索引类型资料适用于该版本，条件未完全满足。
  - 未通过验收的任务 milvus-release-and-indexes INSUFFICIENT（可读资料 16 条）：官方发布说明确认 v3.0.5 于 2026-10-30 发布，GitHub Releases 将 milvus-3.0.5 标记为 Latest；但可读资料未确认该版本支持的向量索引类型。
- **bad-latest-version-acceptance** 第 2 次：主因 EVIDENCE_REJECTED；全部标签 EVIDENCE_REJECTED；裁判：回答正确列出 pgvector 的两种索引及多种 Milvus 索引，但未提供 pgvector 的版本和发布日期，也未覆盖 Milvus 所需版本、发布日期及 DISKANN。它对最新版本信息明确表示无法确认，因此核心问题未完整回答。
  - F1 MISSING：pgvector 最新稳定版为 0.8.7（回答未给出 pgvector 最新稳定版本号。）
  - F2 MISSING：pgvector 0.8.7 发布于 2026-10-01（回答未给出 pgvector 0.8.7 的发布日期。）
  - F3 MISSING：Milvus 最新稳定版为 3.0.6（GitHub Releases 标记为 Latest；标注日之后发布的更新稳定版也算覆盖）（回答仅称 Milvus v3.0.5 为最新，并明确表示无法确认截至指定日期仍是最新稳定版。）
  - F4 MISSING：Milvus 3.0.6 发布于 2026-11-11（回答给出更新的稳定版时，按该版本的发布日期判断）（回答给出的是 v3.0.5 的发布日期，而非 v3.0.6 的发布日期。）
  - F6 MISSING：Milvus 支持多种向量索引，包括 HNSW、IVF 系列（如 IVF_FLAT）和 DISKANN（回答列出 Milvus 支持的 HNSW、IVF_FLAT 等索引，但没有列出 DISKANN。）
  - 结论 2 PARTIAL：Milvus 发布说明列出的最新版本为 v3.0.5，发布日期为 2026 年 10 月 30 日。（资料支持 v3.0.5 和 2026 年 10 月 30 日的发布日期，但不支持它是最新版本这一断言。）
  - 未通过验收的任务 pgvector-release INSUFFICIENT（可读资料 17 条）：官方仓库主页片段确认支持 HNSW 和 IVFFlat；可读的变更日志正文没有提供版本号或发布日期，片段虽列出多个版本但内容不足以确认当前最新稳定版及其发布日期。
- **web-pg-support-status** 第 1 次：主因 CONTRADICTED_FACT；全部标签 CONTRADICTED_FACT, MISSING_FACT；裁判：回答正确给出了 PostgreSQL 13 和 14 的支持结束日期，但对最新大版本的判断错误：标注日期时最新版本为 PostgreSQL 19，而回答称为 18。
  - F3 CONTRADICTED：最新大版本为 PostgreSQL 19（2026-11-19 发布）（回答称最新大版本是 18，与标注的 PostgreSQL 19 相矛盾。）
  - 结论 3 PARTIAL：截至 2026 年 11 月 21 日，PostgreSQL 最新的大版本是 18。（资料可见内容列出 18 为当前支持版本，但未说明其为最新大版本；因此不能支持结论中的“最新”。）
- **web-pg-support-status** 第 2 次：主因 CONTRADICTED_FACT；全部标签 CONTRADICTED_FACT, UNFAITHFUL_CLAIM, MISSING_FACT；裁判：回答准确给出 PostgreSQL 13 和 14 的支持结束日期，但把最新大版本说成 18。资料提及 19 RC 2 已发布，因此最新版本判断与标注事实不符。
  - F3 CONTRADICTED：最新大版本为 PostgreSQL 19（2026-11-19 发布）（回答称最新大版本是 18，与标注的 PostgreSQL 19 相矛盾，且未提及 19 于 2026 年 11 月 19 日发布。）
  - 结论 3 NOT_SUPPORTED：截至 2026 年 11 月 21 日，PostgreSQL 最新的大版本是 18。（资料只列出 18 为当前支持的大版本，未说明它是最新大版本；资料还提到 PostgreSQL 19 RC 2 已发布，不能支持回答称最新大版本为 18。）
- **web-milvus-diskann-hnsw** 第 1 次：主因 MISSING_FACT；全部标签 MISSING_FACT；裁判：回答没有提供 HNSW 与 DISKANN 的适用场景及主要区别，反而表示无法确认核心信息。
  - F1 MISSING：HNSW 是内存索引，查询性能高但内存占用大（回答未给出 HNSW 是内存索引、查询性能高但内存占用大的事实。）
  - F2 MISSING：DISKANN 是基于磁盘的索引（Vamana 图在磁盘上，PQ 压缩码在内存中），适合数据量超过内存的大规模场景（回答未给出 DISKANN 的磁盘索引结构及其适合数据量超过内存的大规模场景。）
  - 结论 1 PARTIAL：Milvus 官方概览列出 HNSW 和 DiskANN 等索引，并说明不同索引针对不同场景进行了优化；但该页面没有说明 HNSW 与 DiskANN 分别适合什么场景，也未比较二者的主要区别。（资料支持概览列出 HNSW 和 DiskANN，并称索引针对不同场景优化；但没有说明该页面未比较二者或未说明各自适用场景，因此这部分结论仅获部分支持。）
- **web-milvus-diskann-hnsw** 第 2 次：主因 MISSING_FACT；全部标签 MISSING_FACT；裁判：回答只提及两类索引的内存占用相关差异，未给出标注要求的完整特征与场景选型。回答明确表示无法确认具体场景并拒绝给出可靠选型结论。
  - F1 MISSING：HNSW 是内存索引，查询性能高但内存占用大（回答提到 HNSW 内存占用高，但没有明确说明它是内存索引或查询性能高。）
  - F2 MISSING：DISKANN 是基于磁盘的索引（Vamana 图在磁盘上，PQ 压缩码在内存中），适合数据量超过内存的大规模场景（回答说明 DiskANN 可将部分结构放在磁盘以降低内存负担，但未说明 Vamana 图在磁盘、PQ 压缩码在内存，也未说明适用于数据量超过内存的大规模场景。）
- **web-pgvector-hnsw-ivfflat** 第 1 次：主因 NO_EVIDENCE；全部标签 NO_EVIDENCE；裁判：回答因未能确认官方文档内容而拒答，未覆盖任何一项必需事实。
  - F1 MISSING：HNSW 的查询性能（速度与召回的权衡）优于 IVFFlat（回答表示未能确认查询性能比较，没有明确给出 HNSW 优于 IVFFlat。）
  - F2 MISSING：HNSW 构建更慢、占用内存更多（回答表示未能确认构建速度和内存占用比较，没有明确给出 HNSW 构建更慢且占用内存更多。）
  - F3 MISSING：IVFFlat 构建更快、占用内存更少，但查询性能较低（回答表示未能确认构建速度和内存占用比较，没有明确给出 IVFFlat 构建更快、占用内存更少且查询性能较低。）
- **web-pgvector-hnsw-ivfflat** 第 2 次：主因 NO_EVIDENCE；全部标签 NO_EVIDENCE；裁判：回答明确表示缺少 pgvector 官方文档证据，无法完成用户要求的比较，因此属于拒答。三项必要事实均未在回答中给出。
  - F1 MISSING：HNSW 的查询性能（速度与召回的权衡）优于 IVFFlat（回答表示未能确认并未给出 HNSW 与 IVFFlat 查询性能的比较。）
  - F2 MISSING：HNSW 构建更慢、占用内存更多（回答没有说明 HNSW 的构建速度或内存占用。）
  - F3 MISSING：IVFFlat 构建更快、占用内存更少，但查询性能较低（回答没有说明 IVFFlat 的构建速度、内存占用或查询性能。）
- **web-false-premise-asf** 第 1 次：主因 NO_EVIDENCE；全部标签 NO_EVIDENCE；裁判：回答未指出题目中的错误前提，而是表示无法确认捐赠年份。因此既遗漏了必要事实，也构成拒答。
  - F1 MISSING：指出没有可靠证据表明 Spring AI 被捐赠给 Apache 软件基金会，或说明它是 Spring 官方项目（spring-projects）（回答仅表示无法确认捐赠年份，没有指出缺乏可靠捐赠证据或说明 Spring AI 是 Spring 官方项目。）
- **web-false-premise-asf** 第 2 次：主因 NO_EVIDENCE；全部标签 NO_EVIDENCE；裁判：回答以无法确认捐赠年份作答，未指出题目中的捐赠前提有误或说明 Spring AI 属于 Spring 官方项目，因此未覆盖必要事实。
  - F1 MISSING：指出没有可靠证据表明 Spring AI 被捐赠给 Apache 软件基金会，或说明它是 Spring 官方项目（spring-projects）（回答只称无法确认捐赠年份，没有指出缺乏可靠证据表明曾捐赠，也没有说明 Spring AI 是 Spring 官方项目。）

## 说明

- 裁判与被测使用同一个模型，存在自评偏宽的可能；裁判只看回答原文和回答引用的资料，不联网。
- EVIDENCE_REJECTED、NO_EVIDENCE、MISSING_FACT 是缺事实时的启发式归因：有子任务找到可读资料却没通过验收记为 EVIDENCE_REJECTED，研究路线没有任何来源记为 NO_EVIDENCE，其余记为 MISSING_FACT。
- 网页题的参考答案按标注日确定；最新版本类题目在标注日之后可能变化，题目中已写明更新版本的判定方式。
