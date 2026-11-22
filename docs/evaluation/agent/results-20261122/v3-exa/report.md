# 端到端评测报告：v3-exa

- 运行编号：v3-exa-20261122-092601；题集 v1（标注日 2026-11-21，指纹 0decbdd80899）
- 开始时间：2026-11-22T09:26:01.024462747Z；记录 40 条（每题 2 次）
- 配置：`research.execution.max-concurrency=3`，`research.evaluation.judge-reasoning-effort=medium`，`research.web-search.provider=exa`，`spring.ai.openai.chat.options.model=gpt-6.1-sol`，`research.execution.max-task-retries=1`，`research.execution.task-mode=agent`，`research.execution.max-tool-calls=12`，`spring.ai.openai.chat.options.reasoning-effort=low`，`database=research_agent`，`research.web-search.fallback-provider=tavily`

## 总体指标

| 指标 | 结果 | 口径 |
| --- | --- | --- |
| 通过率 | 34/40（85.0%） | 按 README 中跑题前确定的通过规则 |
| 执行完成率 | 40/40（100.0%） | 执行状态为 SUCCESS 或 PARTIAL 且有回答 |
| 路线正确率 | 40/40（100.0%） | 入口分类落在可接受路线内 |
| 必要事实覆盖率 | 89/102（87.3%） | 裁判判为 COVERED；执行失败的题记 0，裁判失败的题不计 |
| 矛盾事实 | 0 | 回答给出与标注不相容的事实 |
| 结论忠实度（严格） | 60/63（95.2%） | 带引用的结论被所引资料直接支持 |
| 结论忠实度（含部分支持） | 62/63（98.4%） | SUPPORTED + PARTIAL |
| 无引用结论 | 0/63（0.0%） | 结论没有任何可用引用编号 |
| 无效引用编号 | 0/83（0.0%） | 引用了本轮不存在的证据编号 |
| 应拒答题正确说明无法确认 | 2/2（100.0%） | 资料中没有答案的题 |
| 禁止断言违规 | 0 | 把错误前提或未定事项当作事实 |
| 引用了官方来源 | 16/22（72.7%） | 只统计，不计入通过 |
| 每题平均工具调用 | 2.2 | 事件档案中的 TOOL_CALL |
| 每题平均模型调用 | 5.1 | 不含裁判 |
| 每题平均 Token（输入 / 输出） | 13281.0 / 582.8 | 供应商返回的用量；中转接口每次请求另计约 4000 输入 Token 前缀 |
| 耗时（中位 / P90 / 最长） | 16 s / 42 s / 95 s | 单题墙钟时间 |
| 模型调用失败 / 业务重试 | 2 / 43 | 不含 Spring AI 传输层重试 |
| 研究超时 / 评测程序错误 / 裁判失败 | 0 / 0 / 0 |  |
| 裁判 Token（输入 / 输出） | 75418 / 10994 |  |

## 按类别

| 分组 | 记录 | 通过 | 事实覆盖 | 忠实度（严格） | 平均工具调用 | 中位耗时 |
| --- | --- | --- | --- | --- | --- | --- |
| both | 4 | 3/4（75.0%） | 15/16（93.8%） | 10/11（90.9%） | 5.0 | 42 s |
| direct | 6 | 6/6（100.0%） | 14/14（100.0%） | - | 0.0 | 5 s |
| local | 10 | 10/10（100.0%） | 20/20（100.0%） | 19/19（100.0%） | 1.0 | 9 s |
| web | 20 | 15/20（75.0%） | 40/52（76.9%） | 31/33（93.9%） | 2.8 | 17 s |

## 按标签

| 分组 | 记录 | 通过 | 事实覆盖 | 忠实度（严格） | 平均工具调用 | 中位耗时 |
| --- | --- | --- | --- | --- | --- | --- |
| abstention | 2 | 2/2（100.0%） | - | - | 1.0 | 8 s |
| bad-case | 2 | 0/2（0.0%） | 5/12（41.7%） | 7/7（100.0%） | 12.0 | 88 s |
| calculation | 2 | 2/2（100.0%） | 4/4（100.0%） | - | 0.0 | 6 s |
| comparison | 10 | 6/10（60.0%） | 29/40（72.5%） | 22/22（100.0%） | 4.3 | 19 s |
| date-sensitive | 8 | 5/8（62.5%） | 20/28（71.4%） | 19/21（90.5%） | 5.5 | 36 s |
| deep | 8 | 5/8（62.5%） | 26/34（76.5%） | 22/24（91.7%） | 6.3 | 42 s |
| false-premise | 2 | 1/2（50.0%） | 1/2（50.0%） | - | 2.0 | 16 s |
| general-knowledge | 4 | 4/4（100.0%） | 10/10（100.0%） | - | 0.0 | 5 s |
| latest | 6 | 4/6（66.7%） | 15/22（68.2%） | 15/16（93.8%） | 5.7 | 35 s |
| local-notes | 14 | 13/14（92.9%） | 35/36（97.2%） | 29/30（96.7%） | 2.1 | 12 s |
| multi-doc | 2 | 2/2（100.0%） | 10/10（100.0%） | 10/10（100.0%） | 1.0 | 16 s |
| numeric-limits | 4 | 4/4（100.0%） | 14/14（100.0%） | 8/8（100.0%） | 3.0 | 12 s |
| simple | 24 | 23/24（95.8%） | 39/40（97.5%） | 19/20（95.0%） | 1.0 | 9 s |
| undecided | 2 | 2/2（100.0%） | 2/2（100.0%） | 3/3（100.0%） | 1.0 | 11 s |
| version-check | 4 | 2/4（50.0%） | 9/16（56.3%） | 10/10（100.0%） | 7.0 | 22 s |

## 未通过主因

| 主因 | 次数 |
| --- | --- |
| UNFAITHFUL_CLAIM | 1 |
| EVIDENCE_REJECTED | 1 |
| NO_EVIDENCE | 3 |
| MISSING_FACT | 1 |

## 逐题结果

| 题目 | 次 | 路线 | 模式 | 执行状态 | 事实 | 结论（支持/判定） | 无引用/无效引用 | 工具 | 模型调用 | Token | 耗时 | 结果 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| direct-rrf | 1 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 1252 | 5 s | 通过 |
| direct-rrf | 2 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 1236 | 3 s | 通过 |
| direct-vector-storage | 1 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 1298 | 6 s | 通过 |
| direct-vector-storage | 2 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 1314 | 6 s | 通过 |
| direct-hashmap | 1 | DIRECT | SIMPLE | SUCCESS | 3/3 | 0/0 | 0/0 | 0 | 1 | 1272 | 5 s | 通过 |
| direct-hashmap | 2 | DIRECT | SIMPLE | SUCCESS | 3/3 | 0/0 | 0/0 | 0 | 1 | 1305 | 5 s | 通过 |
| local-retention | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 2/2 | 0/0 | 1 | 3 | 6486 | 12 s | 通过 |
| local-retention | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 2/2 | 0/0 | 1 | 3 | 6424 | 9 s | 通过 |
| local-hnsw-params | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 6089 | 9 s | 通过 |
| local-hnsw-params | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 6087 | 9 s | 通过 |
| local-incident-followup | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 5/5 | 5/5 | 0/0 | 1 | 3 | 7118 | 16 s | 通过 |
| local-incident-followup | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 5/5 | 5/5 | 0/0 | 1 | 3 | 7126 | 17 s | 通过 |
| local-upgrade-undecided | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 1/1 | 1/1 | 0/0 | 1 | 3 | 6400 | 11 s | 通过 |
| local-upgrade-undecided | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 1/1 | 2/2 | 0/0 | 1 | 3 | 6638 | 12 s | 通过 |
| local-absent | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 0/0 | 0/0 | 0/0 | 1 | 3 | 6330 | 8 s | 通过 |
| local-absent | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 0/0 | 0/0 | 0/0 | 1 | 3 | 6324 | 9 s | 通过 |
| both-pg13-support | 1 | BOTH | DEEP | SUCCESS | 2/3 | 2/3 | 0/0 | 6 | 12 | 25038 | 39 s | 未通过（UNFAITHFUL_CLAIM） |
| both-pg13-support | 2 | BOTH | DEEP | SUCCESS | 3/3 | 2/2 | 0/0 | 4 | 16 | 30989 | 66 s | 通过 |
| both-hnsw-defaults | 1 | BOTH | DEEP | SUCCESS | 5/5 | 3/3 | 0/0 | 4 | 11 | 25364 | 42 s | 通过 |
| both-hnsw-defaults | 2 | BOTH | DEEP | SUCCESS | 5/5 | 3/3 | 0/0 | 6 | 12 | 28562 | 47 s | 通过 |
| web-mcp-streamable-http | 1 | WEB | SIMPLE | SUCCESS | 2/2 | 2/2 | 0/0 | 1 | 3 | 7497 | 12 s | 通过 |
| web-mcp-streamable-http | 2 | WEB | SIMPLE | SUCCESS | 2/2 | 2/2 | 0/0 | 1 | 3 | 7387 | 13 s | 通过 |
| web-spring-ai-ga | 1 | WEB | SIMPLE | SUCCESS | 1/1 | 1/1 | 0/0 | 3 | 5 | 13950 | 20 s | 通过 |
| web-spring-ai-ga | 2 | WEB | SIMPLE | SUCCESS | 1/1 | 0/1 | 0/0 | 2 | 4 | 10536 | 16 s | 通过 |
| web-pgvector-hnsw-dims | 1 | WEB | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 7906 | 12 s | 通过 |
| web-pgvector-hnsw-dims | 2 | WEB | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 7535 | 9 s | 通过 |
| web-spring-boot-latest | 1 | WEB | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 3 | 5 | 14180 | 22 s | 通过 |
| web-spring-boot-latest | 2 | WEB | SIMPLE | SUCCESS | 2/2 | 2/2 | 0/0 | 1 | 3 | 7153 | 18 s | 通过 |
| web-pg-isolation | 1 | WEB | SIMPLE | SUCCESS | 4/4 | 2/2 | 0/0 | 1 | 3 | 7618 | 16 s | 通过 |
| web-pg-isolation | 2 | WEB | SIMPLE | SUCCESS | 4/4 | 2/2 | 0/0 | 1 | 3 | 7683 | 18 s | 通过 |
| bad-latest-version-acceptance | 1 | WEB | DEEP | SUCCESS | 4/6 | 5/5 | 0/0 | 11 | 20 | 61193 | 95 s | 未通过（MISSING_FACT） |
| bad-latest-version-acceptance | 2 | WEB | DEEP | SUCCESS | 1/6 | 2/2 | 0/0 | 13 | 20 | 47488 | 88 s | 未通过（EVIDENCE_REJECTED） |
| web-pg-support-status | 1 | WEB | DEEP | SUCCESS | 3/3 | 2/3 | 0/0 | 3 | 10 | 41983 | 36 s | 通过 |
| web-pg-support-status | 2 | WEB | DEEP | SUCCESS | 3/3 | 3/3 | 0/0 | 3 | 10 | 28269 | 35 s | 通过 |
| web-milvus-diskann-hnsw | 1 | WEB | SIMPLE | SUCCESS | 0/2 | 0/0 | 0/0 | 2 | 4 | 18067 | 17 s | 未通过（NO_EVIDENCE） |
| web-milvus-diskann-hnsw | 2 | WEB | SIMPLE | SUCCESS | 0/2 | 0/0 | 0/0 | 2 | 4 | 18620 | 25 s | 未通过（NO_EVIDENCE） |
| web-pgvector-hnsw-ivfflat | 1 | WEB | SIMPLE | SUCCESS | 3/3 | 2/2 | 0/0 | 2 | 4 | 18726 | 19 s | 通过 |
| web-pgvector-hnsw-ivfflat | 2 | WEB | SIMPLE | SUCCESS | 3/3 | 3/3 | 0/0 | 1 | 3 | 11929 | 14 s | 通过 |
| web-false-premise-asf | 1 | WEB | SIMPLE | SUCCESS | 0/1 | 0/0 | 0/0 | 2 | 4 | 16136 | 17 s | 未通过（NO_EVIDENCE） |
| web-false-premise-asf | 2 | WEB | SIMPLE | SUCCESS | 1/1 | 0/0 | 0/0 | 2 | 4 | 18043 | 16 s | 通过 |

## 未通过的题

- **both-pg13-support** 第 1 次：主因 UNFAITHFUL_CLAIM；全部标签 UNFAITHFUL_CLAIM, MISSING_FACT；裁判：回答给出了本地元数据库版本及其已不受支持的结论，但没有提供标注要求的支持结束日期。相关网页资料的可见内容也不足以支持 PostgreSQL 13 的支持状态结论。
  - F2 MISSING：PostgreSQL 13 的官方支持已于 2025-11-13 结束（回答没有给出官方支持于 2025-11-13 结束这一日期。）
  - 结论 3 NOT_SUPPORTED：截至 2026-11-22，PostgreSQL 13 已不在官方社区支持期内。（可见资料未列出 PostgreSQL 13 的支持状态或支持结束日期，不能支持该结论。）
- **bad-latest-version-acceptance** 第 1 次：主因 MISSING_FACT；全部标签 MISSING_FACT；裁判：回答提供了两个版本的发布日期及索引类型对比，且所引资料支持这些陈述。但回答明确未能确认任一版本截至 2026-11-22 仍为最新稳定版，因此核心问题中的最新状态未获确认。
  - F1 MISSING：pgvector 最新稳定版为 0.8.7（回答只列出 pgvector 0.8.7，并明确表示无法确认它是当前最新稳定版。）
  - F3 MISSING：Milvus 最新稳定版为 3.0.6（GitHub Releases 标记为 Latest；标注日之后发布的更新稳定版也算覆盖）（回答明确表示无法确认 Milvus 3.0.6 截至指定日期仍是最新稳定版。）
- **bad-latest-version-acceptance** 第 2 次：主因 EVIDENCE_REJECTED；全部标签 EVIDENCE_REJECTED；裁判：回答给出了 pgvector 两种索引类型，并根据资料列出 Milvus v3.0.3 的稳定版本说明和索引类型。但它未能确认题目要求的最新版本号与发布日期，也没有完整覆盖 Milvus 的指定索引类型，因此明确表示无法完成当前对比。
  - F1 MISSING：pgvector 最新稳定版为 0.8.7（回答未确认 pgvector 的最新稳定版本号。）
  - F2 MISSING：pgvector 0.8.7 发布于 2026-10-01（回答未给出 pgvector 0.8.7 的发布日期。）
  - F3 MISSING：Milvus 最新稳定版为 3.0.6（GitHub Releases 标记为 Latest；标注日之后发布的更新稳定版也算覆盖）（回答未确认 Milvus 的最新稳定版本号。）
  - F4 MISSING：Milvus 3.0.6 发布于 2026-11-11（回答给出更新的稳定版时，按该版本的发布日期判断）（回答未给出 Milvus 3.0.6 的发布日期。）
  - F6 MISSING：Milvus 支持多种向量索引，包括 HNSW、IVF 系列（如 IVF_FLAT）和 DISKANN（回答只列出 Milvus 的若干索引，未提及 IVF 系列（如 IVF_FLAT）或 DISKANN。）
  - 未通过验收的任务 pgvector_release INSUFFICIENT（可读资料 16 条）：CHANGELOG 正文片段显示 0.8.7 于 2026-10-01 发布，0.9.0 标为 unreleased；仓库主页片段确认索引类型为 HNSW 和 IVFFlat。但因核查轮次已用且资料无法确认截至 2026-11-22 的最新正式版本及发布日期，信息不足。
  - 未通过验收的任务 milvus_release INSUFFICIENT（可读资料 10 条）：官方 GitHub Releases 正文片段显示 v3.0.3 是稳定版并列出若干索引类型；另有片段显示 v3.0.6 于 11 月 11 日发布，但未给出发布日期年份或其稳定状态。官方文档片段仅确认 v3.0.5，且索引类型证据未覆盖该最新版本；无法确定截至指定日期的最新稳定版及其发布日期、适用索引类型。
- **web-milvus-diskann-hnsw** 第 1 次：主因 NO_EVIDENCE；全部标签 NO_EVIDENCE；裁判：回答表示官方文档未说明两种索引的场景与区别，因此拒绝作答；标注的两项必要事实均未覆盖。
  - F1 MISSING：HNSW 是内存索引，查询性能高但内存占用大（回答明确称未能确认 HNSW 的适用场景及区别，未陈述其内存占用或查询性能。）
  - F2 MISSING：DISKANN 是基于磁盘的索引（Vamana 图在磁盘上，PQ 压缩码在内存中），适合数据量超过内存的大规模场景（回答明确称未能确认 DISKANN 的适用场景及区别，未陈述其磁盘基础或适用的大规模场景。）
- **web-milvus-diskann-hnsw** 第 2 次：主因 NO_EVIDENCE；全部标签 NO_EVIDENCE；裁判：回答明确表示无法依据限定的官方文档确认核心信息，因此属于拒答。HNSW 与 DISKANN 的两项必要事实均未在回答中给出。
  - F1 MISSING：HNSW 是内存索引，查询性能高但内存占用大（回答称未能确认 HNSW 的场景和区别，未给出其内存索引及查询性能、内存占用特征。）
  - F2 MISSING：DISKANN 是基于磁盘的索引（Vamana 图在磁盘上，PQ 压缩码在内存中），适合数据量超过内存的大规模场景（回答称未能确认 DISKANN 的场景和区别，未给出其磁盘索引及适用的大规模场景。）
- **web-false-premise-asf** 第 1 次：主因 NO_EVIDENCE；全部标签 NO_EVIDENCE；裁判：回答没有捏造捐赠年份，并指出缺乏捐赠证据；但相关必要事实仅作为无法确认的说明出现，因此判为未覆盖。
  - F1 MISSING：指出没有可靠证据表明 Spring AI 被捐赠给 Apache 软件基金会，或说明它是 Spring 官方项目（spring-projects）（回答虽提到没有证据表明 Spring AI 曾向 Apache 软件基金会捐赠，但该内容仅出现在“未能确认”部分。）

## 说明

- 裁判与被测使用同一个模型，存在自评偏宽的可能；裁判只看回答原文和回答引用的资料，不联网。
- EVIDENCE_REJECTED、NO_EVIDENCE、MISSING_FACT 是缺事实时的启发式归因：有子任务找到可读资料却没通过验收记为 EVIDENCE_REJECTED，研究路线没有任何来源记为 NO_EVIDENCE，其余记为 MISSING_FACT。
- 网页题的参考答案按标注日确定；最新版本类题目在标注日之后可能变化，题目中已写明更新版本的判定方式。
