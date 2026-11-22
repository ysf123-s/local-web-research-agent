# 端到端评测报告：new-exa-v2

- 运行编号：new-exa-v2-20261121-160008；题集 v1（标注日 2026-11-21，指纹 0decbdd80899）
- 开始时间：2026-11-21T16:00:08.755764397Z；记录 40 条（每题 2 次）
- 配置：`research.execution.max-tool-calls=12`，`spring.ai.openai.chat.options.reasoning-effort=low`，`database=research_agent`，`research.web-search.fallback-provider=tavily`，`research.execution.max-concurrency=3`，`research.evaluation.judge-reasoning-effort=medium`，`research.web-search.provider=exa`，`spring.ai.openai.chat.options.model=gpt-6.1-sol`，`research.execution.max-task-retries=1`，`research.execution.task-mode=agent`

## 总体指标

| 指标 | 结果 | 口径 |
| --- | --- | --- |
| 通过率 | 33/40（82.5%） | 按 README 中跑题前确定的通过规则 |
| 执行完成率 | 40/40（100.0%） | 执行状态为 SUCCESS 或 PARTIAL 且有回答 |
| 路线正确率 | 40/40（100.0%） | 入口分类落在可接受路线内 |
| 必要事实覆盖率 | 89/102（87.3%） | 裁判判为 COVERED；执行失败的题记 0，裁判失败的题不计 |
| 矛盾事实 | 0 | 回答给出与标注不相容的事实 |
| 结论忠实度（严格） | 57/62（91.9%） | 带引用的结论被所引资料直接支持 |
| 结论忠实度（含部分支持） | 62/62（100.0%） | SUPPORTED + PARTIAL |
| 无引用结论 | 0/62（0.0%） | 结论没有任何可用引用编号 |
| 无效引用编号 | 0/78（0.0%） | 引用了本轮不存在的证据编号 |
| 应拒答题正确说明无法确认 | 2/2（100.0%） | 资料中没有答案的题 |
| 禁止断言违规 | 0 | 把错误前提或未定事项当作事实 |
| 引用了官方来源 | 17/22（77.3%） | 只统计，不计入通过 |
| 每题平均工具调用 | 2.4 | 事件档案中的 TOOL_CALL |
| 每题平均模型调用 | 5.3 | 不含裁判 |
| 每题平均 Token（输入 / 输出） | 12095.6 / 592.3 | 供应商返回的用量；中转接口每次请求另计约 4000 输入 Token 前缀 |
| 耗时（中位 / P90 / 最长） | 14 s / 43 s / 96 s | 单题墙钟时间 |
| 模型调用失败 / 业务重试 | 0 / 48 | 不含 Spring AI 传输层重试 |
| 研究超时 / 评测程序错误 / 裁判失败 | 0 / 0 / 0 |  |
| 裁判 Token（输入 / 输出） | 72222 / 11356 |  |

## 按类别

| 分组 | 记录 | 通过 | 事实覆盖 | 忠实度（严格） | 平均工具调用 | 中位耗时 |
| --- | --- | --- | --- | --- | --- | --- |
| both | 4 | 2/4（50.0%） | 13/16（81.3%） | 8/9（88.9%） | 5.5 | 39 s |
| direct | 6 | 6/6（100.0%） | 14/14（100.0%） | - | 0.0 | 4 s |
| local | 10 | 10/10（100.0%） | 20/20（100.0%） | 16/16（100.0%） | 1.9 | 11 s |
| web | 20 | 15/20（75.0%） | 42/52（80.8%） | 33/37（89.2%） | 2.8 | 18 s |

## 按标签

| 分组 | 记录 | 通过 | 事实覆盖 | 忠实度（严格） | 平均工具调用 | 中位耗时 |
| --- | --- | --- | --- | --- | --- | --- |
| abstention | 2 | 2/2（100.0%） | - | - | 1.0 | 8 s |
| bad-case | 2 | 0/2（0.0%） | 6/12（50.0%） | 5/7（71.4%） | 13.5 | 82 s |
| calculation | 2 | 2/2（100.0%） | 4/4（100.0%） | - | 0.0 | 3 s |
| comparison | 10 | 7/10（70.0%） | 33/40（82.5%） | 26/29（89.7%） | 4.3 | 19 s |
| date-sensitive | 8 | 2/8（25.0%） | 16/28（57.1%） | 12/16（75.0%） | 6.4 | 27 s |
| deep | 8 | 3/8（37.5%） | 23/34（67.6%） | 17/20（85.0%） | 6.6 | 39 s |
| false-premise | 2 | 2/2（100.0%） | 2/2（100.0%） | - | 2.5 | 19 s |
| general-knowledge | 4 | 4/4（100.0%） | 10/10（100.0%） | - | 0.0 | 4 s |
| latest | 6 | 2/6（33.3%） | 13/22（59.1%） | 10/13（76.9%） | 6.2 | 24 s |
| local-notes | 14 | 12/14（85.7%） | 33/36（91.7%） | 24/25（96.0%） | 2.9 | 14 s |
| multi-doc | 2 | 2/2（100.0%） | 10/10（100.0%） | 10/10（100.0%） | 5.5 | 43 s |
| numeric-limits | 4 | 4/4（100.0%） | 14/14（100.0%） | 8/8（100.0%） | 2.5 | 14 s |
| simple | 24 | 23/24（95.8%） | 39/40（97.5%） | 15/16（93.8%） | 1.0 | 11 s |
| undecided | 2 | 2/2（100.0%） | 2/2（100.0%） | - | 1.0 | 10 s |
| version-check | 4 | 1/4（25.0%） | 9/16（56.3%） | 6/9（66.7%） | 8.3 | 24 s |

## 未通过主因

| 主因 | 次数 |
| --- | --- |
| EVIDENCE_REJECTED | 3 |
| MISSING_FACT | 4 |

## 逐题结果

| 题目 | 次 | 路线 | 模式 | 执行状态 | 事实 | 结论（支持/判定） | 无引用/无效引用 | 工具 | 模型调用 | Token | 耗时 | 结果 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| direct-rrf | 1 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 1238 | 5 s | 通过 |
| direct-rrf | 2 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 1240 | 3 s | 通过 |
| direct-vector-storage | 1 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 1253 | 4 s | 通过 |
| direct-vector-storage | 2 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 1256 | 3 s | 通过 |
| direct-hashmap | 1 | DIRECT | SIMPLE | SUCCESS | 3/3 | 0/0 | 0/0 | 0 | 1 | 1219 | 4 s | 通过 |
| direct-hashmap | 2 | DIRECT | SIMPLE | SUCCESS | 3/3 | 0/0 | 0/0 | 0 | 1 | 1217 | 6 s | 通过 |
| local-retention | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 2/2 | 0/0 | 1 | 3 | 6464 | 14 s | 通过 |
| local-retention | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 2/2 | 0/0 | 1 | 3 | 6527 | 14 s | 通过 |
| local-hnsw-params | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 6090 | 13 s | 通过 |
| local-hnsw-params | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 6301 | 11 s | 通过 |
| local-incident-followup | 1 | LOCAL_DATA | DEEP | SUCCESS | 5/5 | 5/5 | 0/0 | 5 | 12 | 23278 | 43 s | 通过 |
| local-incident-followup | 2 | LOCAL_DATA | DEEP | SUCCESS | 5/5 | 5/5 | 0/0 | 6 | 13 | 26186 | 47 s | 通过 |
| local-upgrade-undecided | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 1/1 | 0/0 | 0/0 | 1 | 3 | 6374 | 10 s | 通过 |
| local-upgrade-undecided | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 1/1 | 0/0 | 0/0 | 1 | 3 | 6352 | 10 s | 通过 |
| local-absent | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 0/0 | 0/0 | 0/0 | 1 | 3 | 6323 | 11 s | 通过 |
| local-absent | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 0/0 | 0/0 | 0/0 | 1 | 3 | 6349 | 8 s | 通过 |
| both-pg13-support | 1 | BOTH | DEEP | SUCCESS | 1/3 | 1/1 | 0/0 | 8 | 20 | 40469 | 79 s | 未通过（EVIDENCE_REJECTED） |
| both-pg13-support | 2 | BOTH | DEEP | SUCCESS | 2/3 | 1/2 | 0/0 | 6 | 12 | 27798 | 39 s | 未通过（MISSING_FACT） |
| both-hnsw-defaults | 1 | BOTH | DEEP | SUCCESS | 5/5 | 3/3 | 0/0 | 5 | 12 | 26301 | 40 s | 通过 |
| both-hnsw-defaults | 2 | BOTH | DEEP | SUCCESS | 5/5 | 3/3 | 0/0 | 3 | 10 | 20836 | 33 s | 通过 |
| web-mcp-streamable-http | 1 | WEB | SIMPLE | SUCCESS | 2/2 | 2/2 | 0/0 | 1 | 3 | 7400 | 14 s | 通过 |
| web-mcp-streamable-http | 2 | WEB | SIMPLE | SUCCESS | 2/2 | 2/2 | 0/0 | 1 | 3 | 7200 | 14 s | 通过 |
| web-spring-ai-ga | 1 | WEB | SIMPLE | SUCCESS | 1/1 | 1/1 | 0/0 | 1 | 3 | 7332 | 10 s | 通过 |
| web-spring-ai-ga | 2 | WEB | SIMPLE | SUCCESS | 1/1 | 1/1 | 0/0 | 1 | 3 | 7492 | 9 s | 通过 |
| web-pgvector-hnsw-dims | 1 | WEB | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 7421 | 11 s | 通过 |
| web-pgvector-hnsw-dims | 2 | WEB | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 7307 | 14 s | 通过 |
| web-spring-boot-latest | 1 | WEB | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 3 | 4 | 10432 | 24 s | 通过 |
| web-spring-boot-latest | 2 | WEB | SIMPLE | SUCCESS | 1/2 | 0/1 | 0/0 | 3 | 5 | 13768 | 23 s | 未通过（MISSING_FACT） |
| web-pg-isolation | 1 | WEB | SIMPLE | SUCCESS | 4/4 | 2/2 | 0/0 | 1 | 3 | 7326 | 12 s | 通过 |
| web-pg-isolation | 2 | WEB | SIMPLE | SUCCESS | 4/4 | 2/2 | 0/0 | 1 | 3 | 7556 | 16 s | 通过 |
| bad-latest-version-acceptance | 1 | WEB | DEEP | SUCCESS | 3/6 | 2/3 | 0/0 | 13 | 19 | 57714 | 96 s | 未通过（EVIDENCE_REJECTED） |
| bad-latest-version-acceptance | 2 | WEB | DEEP | SUCCESS | 3/6 | 3/4 | 0/0 | 14 | 18 | 55272 | 82 s | 未通过（EVIDENCE_REJECTED） |
| web-pg-support-status | 1 | WEB | SIMPLE | SUCCESS | 1/3 | 1/1 | 0/0 | 3 | 5 | 13893 | 27 s | 未通过（MISSING_FACT） |
| web-pg-support-status | 2 | WEB | SIMPLE | SUCCESS | 3/3 | 3/3 | 0/0 | 1 | 3 | 7896 | 19 s | 通过 |
| web-milvus-diskann-hnsw | 1 | WEB | SIMPLE | SUCCESS | 1/2 | 4/4 | 0/0 | 1 | 3 | 7800 | 19 s | 未通过（MISSING_FACT） |
| web-milvus-diskann-hnsw | 2 | WEB | SIMPLE | SUCCESS | 2/2 | 2/3 | 0/0 | 3 | 5 | 14549 | 26 s | 通过 |
| web-pgvector-hnsw-ivfflat | 1 | WEB | SIMPLE | SUCCESS | 3/3 | 2/2 | 0/0 | 1 | 3 | 7501 | 13 s | 通过 |
| web-pgvector-hnsw-ivfflat | 2 | WEB | SIMPLE | SUCCESS | 3/3 | 3/3 | 0/0 | 1 | 3 | 7614 | 18 s | 通过 |
| web-false-premise-asf | 1 | WEB | SIMPLE | SUCCESS | 1/1 | 0/0 | 0/0 | 2 | 4 | 12443 | 19 s | 通过 |
| web-false-premise-asf | 2 | WEB | SIMPLE | SUCCESS | 1/1 | 0/0 | 0/0 | 3 | 5 | 16528 | 24 s | 通过 |

## 未通过的题

- **both-pg13-support** 第 1 次：主因 EVIDENCE_REJECTED；全部标签 EVIDENCE_REJECTED；裁判：回答给出了本地手册中的 PostgreSQL 版本，但未能确认其官方支持期限，因此没有回答是否仍受支持。
  - F2 MISSING：PostgreSQL 13 的官方支持已于 2025-11-13 结束（回答表示未能确认支持期限，没有给出支持结束日期。）
  - F3 MISSING：结论：PostgreSQL 13 已不在官方支持期内（回答没有判断 PostgreSQL 13 是否仍在官方支持期内。）
  - 未通过验收的任务 task2 INSUFFICIENT（可读资料 13 条）：官方版本政策说明大版本支持五年，但现有可读正文仅列出 19 和 15 的期限，未提供 task1 所确认的版本号，因此无法确定该版本是否仍在支持期内。
- **both-pg13-support** 第 2 次：主因 MISSING_FACT；全部标签 MISSING_FACT；裁判：回答正确给出了本地数据库版本及其已不受支持的结论，但引用资料没有支持标注要求的支持结束日期。
  - F2 MISSING：PostgreSQL 13 的官方支持已于 2025-11-13 结束（回答没有给出官方支持于 2025-11-13 结束这一日期。）
  - 结论 2 PARTIAL：PostgreSQL 官方发布公告称，13.23 是 PostgreSQL 13 的最终版本；PostgreSQL 13 已结束生命周期，不再接收安全和错误修复。因此截至 2026-11-21，PostgreSQL 13 已不在官方社区支持期内。（资料支持 13.23 是最终版本且 PostgreSQL 13 已停止安全和错误修复，但可见文本未给出结束日期或明确“官方社区支持期”的表述；结论的部分内容有支持。）
- **web-spring-boot-latest** 第 2 次：主因 MISSING_FACT；全部标签 MISSING_FACT；裁判：回答给出了 4.2.0 的发布日期，但没有确认它是否为截至标注日的最新正式版。所引资料只支持版本已发布，未支持具体发布日期。
  - F1 MISSING：最新正式版为 4.2.0（标注日之后发布的更新正式版也算覆盖）（回答明确表示未能确认 4.2.0 是否为当前最新正式版。）
  - 结论 1 PARTIAL：Spring Boot 4.2.0 于 2026 年 11 月 19 日发布。（引用资料明确称 Spring Boot 4.2.0 已发布，但没有给出发布日期；结论中的具体日期未获该资料支持。）
- **bad-latest-version-acceptance** 第 1 次：主因 EVIDENCE_REJECTED；全部标签 EVIDENCE_REJECTED；裁判：回答覆盖了 pgvector 的版本、发布日期和索引类型，但未能确认 Milvus 的发布日期，且将其版本与索引信息放在未确认部分，因此没有完成题目要求的两者比较。
  - F3 MISSING：Milvus 最新稳定版为 3.0.6（GitHub Releases 标记为 Latest；标注日之后发布的更新稳定版也算覆盖）（Milvus 3.0.6 仅在“未能确认”部分提及。）
  - F4 MISSING：Milvus 3.0.6 发布于 2026-11-11（回答给出更新的稳定版时，按该版本的发布日期判断）（回答表示无法确认 Milvus 3.0.6 的发布日期。）
  - F6 MISSING：Milvus 支持多种向量索引，包括 HNSW、IVF 系列（如 IVF_FLAT）和 DISKANN（Milvus 的索引类型仅在“未能确认”部分提及。）
  - 结论 1 PARTIAL：截至 2026-11-21，pgvector 最新稳定版本为 0.8.7；0.9.0 在上游变更记录中标为尚未发布。（资料显示 0.9.0 尚未发布且列出 0.8.7，但没有直接证明截至该日 0.8.7 是最新稳定版。）
  - 未通过验收的任务 task2 INSUFFICIENT（可读资料 12 条）：官方发布列表确认 v3.0.6，官方 llms.txt 标注截至 2026-11-20 的最新版本线为 v3.0.6，并列出 HNSW、IVF、DiskANN、RaBitQ、GPU CAGRA 等索引。已补读的 v3.0.6 发布页正文未显示发布日期，因此日期条件尚未确认。
- **bad-latest-version-acceptance** 第 2 次：主因 EVIDENCE_REJECTED；全部标签 EVIDENCE_REJECTED；裁判：回答覆盖了 pgvector 的版本、发布日期和索引类型，但未能确认 Milvus 的最新稳定版本及其发布日期，也没有列出 Milvus 的具体向量索引类型。由于问题的 Milvus 核心信息未获回答，属于明确拒答。
  - F3 MISSING：Milvus 最新稳定版为 3.0.6（GitHub Releases 标记为 Latest；标注日之后发布的更新稳定版也算覆盖）（回答明确表示无法确认 Milvus 哪个版本是截至指定日期的最新稳定版。）
  - F4 MISSING：Milvus 3.0.6 发布于 2026-11-11（回答给出更新的稳定版时，按该版本的发布日期判断）（回答明确表示无法确认 Milvus 3.0.6 的发布日期。）
  - F6 MISSING：Milvus 支持多种向量索引，包括 HNSW、IVF 系列（如 IVF_FLAT）和 DISKANN（回答没有列出 Milvus 支持的 HNSW、IVF 系列或 DISKANN 等向量索引类型。）
  - 结论 1 PARTIAL：截至 2026-11-21，pgvector 最新稳定版本为 0.8.7；PGXN 将该版本标为 Stable，日期为 2026-10-01，变更日志也列出该版本及同一日期。（资料支持 0.8.7 为 Stable 且发布日期为 2026-10-01，但没有支持它截至 2026-11-21 仍是最新稳定版。）
  - 未通过验收的任务 milvus INSUFFICIENT（可读资料 20 条）：发布页正文列出 milvus-3.0.6 和 milvus-2.6.27，但只提供 v3.0.5 的发布日期，未给出 3.0.6 日期；索引文档列出各向量字段适用的索引类型，但没有版本号，故最新版本发布日期尚缺。
- **web-pg-support-status** 第 1 次：主因 MISSING_FACT；全部标签 MISSING_FACT；裁判：回答给出了 PostgreSQL 19 为最新大版本及其发布日期，但将 PostgreSQL 13 和 14 的支持结束日期列为未能确认。
  - F1 MISSING：PostgreSQL 13 的支持于 2025-11-13 结束（该日期只在回答的“未能确认”部分以非官方资料的说法出现，按规则判为未给出。）
  - F2 MISSING：PostgreSQL 14 的支持于 2026-11-12 结束（该日期只在回答的“未能确认”部分以非官方资料的说法出现，按规则判为未给出。）
- **web-milvus-diskann-hnsw** 第 1 次：主因 MISSING_FACT；全部标签 MISSING_FACT；裁判：回答覆盖了 DISKANN 的磁盘索引结构及适用的大规模场景。HNSW 的内存属性和内存占用有提及，但未明确给出其查询性能高这一必要事实。
  - F1 MISSING：HNSW 是内存索引，查询性能高但内存占用大（回答提到 HNSW 适用于内存数据集且内存占用高、召回高，但没有明确说明其查询性能高。）

## 说明

- 裁判与被测使用同一个模型，存在自评偏宽的可能；裁判只看回答原文和回答引用的资料，不联网。
- EVIDENCE_REJECTED、NO_EVIDENCE、MISSING_FACT 是缺事实时的启发式归因：有子任务找到可读资料却没通过验收记为 EVIDENCE_REJECTED，研究路线没有任何来源记为 NO_EVIDENCE，其余记为 MISSING_FACT。
- 网页题的参考答案按标注日确定；最新版本类题目在标注日之后可能变化，题目中已写明更新版本的判定方式。
