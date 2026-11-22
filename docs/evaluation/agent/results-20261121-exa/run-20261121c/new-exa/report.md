# 端到端评测报告：new-exa

- 运行编号：new-exa-20261121-152940；题集 v1（标注日 2026-11-21，指纹 0decbdd80899）
- 开始时间：2026-11-21T15:29:40.915288904Z；记录 40 条（每题 2 次）
- 配置：`research.evaluation.judge-reasoning-effort=medium`，`research.execution.max-concurrency=3`，`research.web-search.fallback-provider=tavily`，`database=research_agent`，`spring.ai.openai.chat.options.reasoning-effort=low`，`research.execution.max-tool-calls=12`，`research.execution.task-mode=agent`，`research.execution.max-task-retries=1`，`spring.ai.openai.chat.options.model=gpt-6.1-sol`，`research.web-search.provider=exa`

## 总体指标

| 指标 | 结果 | 口径 |
| --- | --- | --- |
| 通过率 | 35/40（87.5%） | 按 README 中跑题前确定的通过规则 |
| 执行完成率 | 40/40（100.0%） | 执行状态为 SUCCESS 或 PARTIAL 且有回答 |
| 路线正确率 | 40/40（100.0%） | 入口分类落在可接受路线内 |
| 必要事实覆盖率 | 90/102（88.2%） | 裁判判为 COVERED；执行失败的题记 0，裁判失败的题不计 |
| 矛盾事实 | 0 | 回答给出与标注不相容的事实 |
| 结论忠实度（严格） | 54/59（91.5%） | 带引用的结论被所引资料直接支持 |
| 结论忠实度（含部分支持） | 59/59（100.0%） | SUPPORTED + PARTIAL |
| 无引用结论 | 0/59（0.0%） | 结论没有任何可用引用编号 |
| 无效引用编号 | 0/80（0.0%） | 引用了本轮不存在的证据编号 |
| 应拒答题正确说明无法确认 | 2/2（100.0%） | 资料中没有答案的题 |
| 禁止断言违规 | 0 | 把错误前提或未定事项当作事实 |
| 引用了官方来源 | 18/22（81.8%） | 只统计，不计入通过 |
| 每题平均工具调用 | 2.3 | 事件档案中的 TOOL_CALL |
| 每题平均模型调用 | 5.3 | 不含裁判 |
| 每题平均 Token（输入 / 输出） | 11486.7 / 586.8 | 供应商返回的用量；中转接口每次请求另计约 4000 输入 Token 前缀 |
| 耗时（中位 / P90 / 最长） | 13 s / 44 s / 82 s | 单题墙钟时间 |
| 模型调用失败 / 业务重试 | 1 / 51 | 不含 Spring AI 传输层重试 |
| 研究超时 / 评测程序错误 / 裁判失败 | 0 / 0 / 0 |  |
| 裁判 Token（输入 / 输出） | 75330 / 11419 |  |

## 按类别

| 分组 | 记录 | 通过 | 事实覆盖 | 忠实度（严格） | 平均工具调用 | 中位耗时 |
| --- | --- | --- | --- | --- | --- | --- |
| both | 4 | 2/4（50.0%） | 12/16（75.0%） | 9/10（90.0%） | 6.3 | 38 s |
| direct | 6 | 6/6（100.0%） | 14/14（100.0%） | - | 0.0 | 4 s |
| local | 10 | 10/10（100.0%） | 20/20（100.0%） | 16/16（100.0%） | 1.4 | 10 s |
| web | 20 | 17/20（85.0%） | 44/52（84.6%） | 29/33（87.9%） | 2.6 | 16 s |

## 按标签

| 分组 | 记录 | 通过 | 事实覆盖 | 忠实度（严格） | 平均工具调用 | 中位耗时 |
| --- | --- | --- | --- | --- | --- | --- |
| abstention | 2 | 2/2（100.0%） | - | - | 1.0 | 9 s |
| bad-case | 2 | 0/2（0.0%） | 5/12（41.7%） | 2/4（50.0%） | 13.5 | 72 s |
| calculation | 2 | 2/2（100.0%） | 4/4（100.0%） | - | 0.0 | 5 s |
| comparison | 10 | 8/10（80.0%） | 33/40（82.5%） | 21/24（87.5%） | 4.3 | 17 s |
| date-sensitive | 8 | 3/8（37.5%） | 16/28（57.1%） | 13/16（81.3%） | 6.0 | 20 s |
| deep | 8 | 4/8（50.0%） | 23/34（67.6%） | 17/20（85.0%） | 6.8 | 38 s |
| false-premise | 2 | 2/2（100.0%） | 2/2（100.0%） | - | 2.0 | 24 s |
| general-knowledge | 4 | 4/4（100.0%） | 10/10（100.0%） | - | 0.0 | 4 s |
| latest | 6 | 3/6（50.0%） | 14/22（63.6%） | 9/12（75.0%） | 5.5 | 18 s |
| local-notes | 14 | 12/14（85.7%） | 32/36（88.9%） | 25/26（96.2%） | 2.8 | 11 s |
| multi-doc | 2 | 2/2（100.0%） | 10/10（100.0%） | 9/9（100.0%） | 3.0 | 17 s |
| numeric-limits | 4 | 4/4（100.0%） | 14/14（100.0%） | 7/8（87.5%） | 3.0 | 12 s |
| simple | 24 | 23/24（95.8%） | 39/40（97.5%） | 14/16（87.5%） | 1.0 | 10 s |
| undecided | 2 | 2/2（100.0%） | 2/2（100.0%） | 1/1（100.0%） | 1.0 | 9 s |
| version-check | 4 | 1/4（25.0%） | 8/16（50.0%） | 3/6（50.0%） | 7.8 | 20 s |

## 未通过主因

| 主因 | 次数 |
| --- | --- |
| EVIDENCE_REJECTED | 4 |
| MISSING_FACT | 1 |

## 逐题结果

| 题目 | 次 | 路线 | 模式 | 执行状态 | 事实 | 结论（支持/判定） | 无引用/无效引用 | 工具 | 模型调用 | Token | 耗时 | 结果 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| direct-rrf | 1 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 1247 | 4 s | 通过 |
| direct-rrf | 2 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 1239 | 4 s | 通过 |
| direct-vector-storage | 1 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 1241 | 5 s | 通过 |
| direct-vector-storage | 2 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 1241 | 5 s | 通过 |
| direct-hashmap | 1 | DIRECT | SIMPLE | SUCCESS | 3/3 | 0/0 | 0/0 | 0 | 1 | 1237 | 4 s | 通过 |
| direct-hashmap | 2 | DIRECT | SIMPLE | SUCCESS | 3/3 | 0/0 | 0/0 | 0 | 1 | 1197 | 3 s | 通过 |
| local-retention | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 2/2 | 0/0 | 1 | 3 | 6239 | 10 s | 通过 |
| local-retention | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 2/2 | 0/0 | 1 | 3 | 6296 | 11 s | 通过 |
| local-hnsw-params | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 5917 | 11 s | 通过 |
| local-hnsw-params | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 5918 | 10 s | 通过 |
| local-incident-followup | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 5/5 | 4/4 | 0/0 | 1 | 3 | 6912 | 17 s | 通过 |
| local-incident-followup | 2 | LOCAL_DATA | DEEP | SUCCESS | 5/5 | 5/5 | 0/0 | 5 | 12 | 23005 | 44 s | 通过 |
| local-upgrade-undecided | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 1/1 | 1/1 | 0/0 | 1 | 3 | 6217 | 14 s | 通过 |
| local-upgrade-undecided | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 1/1 | 0/0 | 0/0 | 1 | 3 | 6167 | 9 s | 通过 |
| local-absent | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 0/0 | 0/0 | 0/0 | 1 | 3 | 6156 | 9 s | 通过 |
| local-absent | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 0/0 | 0/0 | 0/0 | 1 | 3 | 6178 | 9 s | 通过 |
| both-pg13-support | 1 | BOTH | DEEP | SUCCESS | 1/3 | 2/2 | 0/0 | 8 | 19 | 38331 | 81 s | 未通过（EVIDENCE_REJECTED） |
| both-pg13-support | 2 | BOTH | DEEP | SUCCESS | 1/3 | 2/2 | 0/0 | 7 | 17 | 35078 | 60 s | 未通过（EVIDENCE_REJECTED） |
| both-hnsw-defaults | 1 | BOTH | DEEP | SUCCESS | 5/5 | 3/3 | 0/0 | 5 | 12 | 27023 | 38 s | 通过 |
| both-hnsw-defaults | 2 | BOTH | DEEP | SUCCESS | 5/5 | 2/3 | 0/0 | 5 | 11 | 27881 | 38 s | 通过 |
| web-mcp-streamable-http | 1 | WEB | DEEP | SUCCESS | 2/2 | 2/2 | 0/0 | 2 | 9 | 20017 | 38 s | 通过 |
| web-mcp-streamable-http | 2 | WEB | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 7251 | 11 s | 通过 |
| web-spring-ai-ga | 1 | WEB | SIMPLE | SUCCESS | 1/1 | 1/1 | 0/0 | 1 | 3 | 7320 | 11 s | 通过 |
| web-spring-ai-ga | 2 | WEB | SIMPLE | SUCCESS | 1/1 | 0/1 | 0/0 | 2 | 4 | 10543 | 20 s | 通过 |
| web-pgvector-hnsw-dims | 1 | WEB | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 7054 | 12 s | 通过 |
| web-pgvector-hnsw-dims | 2 | WEB | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 7075 | 8 s | 通过 |
| web-spring-boot-latest | 1 | WEB | SIMPLE | SUCCESS | 2/2 | 0/1 | 0/0 | 1 | 3 | 7522 | 20 s | 通过 |
| web-spring-boot-latest | 2 | WEB | SIMPLE | SUCCESS | 1/2 | 1/1 | 0/0 | 3 | 4 | 10312 | 16 s | 未通过（MISSING_FACT） |
| web-pg-isolation | 1 | WEB | SIMPLE | SUCCESS | 4/4 | 2/2 | 0/0 | 1 | 3 | 7178 | 12 s | 通过 |
| web-pg-isolation | 2 | WEB | SIMPLE | SUCCESS | 4/4 | 2/2 | 0/0 | 1 | 3 | 7183 | 10 s | 通过 |
| bad-latest-version-acceptance | 1 | WEB | DEEP | SUCCESS | 1/6 | 1/1 | 0/0 | 14 | 24 | 60092 | 72 s | 未通过（EVIDENCE_REJECTED） |
| bad-latest-version-acceptance | 2 | WEB | DEEP | SUCCESS | 4/6 | 1/3 | 0/0 | 13 | 19 | 44936 | 82 s | 未通过（EVIDENCE_REJECTED） |
| web-pg-support-status | 1 | WEB | SIMPLE | SUCCESS | 3/3 | 3/3 | 0/0 | 1 | 3 | 7589 | 14 s | 通过 |
| web-pg-support-status | 2 | WEB | SIMPLE | SUCCESS | 3/3 | 3/3 | 0/0 | 1 | 3 | 7514 | 18 s | 通过 |
| web-milvus-diskann-hnsw | 1 | WEB | SIMPLE | SUCCESS | 2/2 | 3/3 | 0/0 | 1 | 3 | 7119 | 16 s | 通过 |
| web-milvus-diskann-hnsw | 2 | WEB | SIMPLE | SUCCESS | 2/2 | 4/4 | 0/0 | 1 | 3 | 7611 | 17 s | 通过 |
| web-pgvector-hnsw-ivfflat | 1 | WEB | SIMPLE | SUCCESS | 3/3 | 1/1 | 0/0 | 1 | 3 | 7323 | 17 s | 通过 |
| web-pgvector-hnsw-ivfflat | 2 | WEB | SIMPLE | SUCCESS | 3/3 | 2/2 | 0/0 | 1 | 3 | 7300 | 13 s | 通过 |
| web-false-premise-asf | 1 | WEB | SIMPLE | SUCCESS | 1/1 | 0/0 | 0/0 | 2 | 4 | 12451 | 24 s | 通过 |
| web-false-premise-asf | 2 | WEB | SIMPLE | SUCCESS | 1/1 | 0/0 | 0/0 | 2 | 5 | 14828 | 26 s | 通过 |

## 未通过的题

- **both-pg13-support** 第 1 次：主因 EVIDENCE_REJECTED；全部标签 EVIDENCE_REJECTED；裁判：回答准确识别了本地资料中的 PostgreSQL 版本，但未判断 PostgreSQL 13 是否仍在官方支持期内。由于核心问题的支持状态未获回答，属于拒答。
  - F2 MISSING：PostgreSQL 13 的官方支持已于 2025-11-13 结束（回答表示未能确认 PostgreSQL 13 官方支持结束日期，未给出 2025-11-13。）
  - F3 MISSING：结论：PostgreSQL 13 已不在官方支持期内（回答明确表示无法判断 PostgreSQL 13 是否仍在官方社区支持期内。）
  - 未通过验收的任务 t2 INSUFFICIENT（可读资料 8 条）：官方版本政策说明大版本自首次发布起支持 5 年；但本任务未提供 t1 确认的具体大版本，无法据此判断该版本截至 2026-11-21 是否仍受支持。
- **both-pg13-support** 第 2 次：主因 EVIDENCE_REJECTED；全部标签 EVIDENCE_REJECTED；裁判：回答覆盖了本地元数据库版本，但未能确认 PostgreSQL 13 的官方支持结束日期或其当前支持状态。
  - F2 MISSING：PostgreSQL 13 的官方支持已于 2025-11-13 结束（回答将 PostgreSQL 13 的支持期限列为未能确认，没有明确给出支持于 2025-11-13 结束。）
  - F3 MISSING：结论：PostgreSQL 13 已不在官方支持期内（回答明确表示无法确认 PostgreSQL 13 截至 2026-11-21 是否仍受支持，没有给出已不在支持期内的结论。）
  - 未通过验收的任务 t2 INSUFFICIENT（可读资料 14 条）：官方政策说明各大版本自首次发布起支持五年；可读正文确认 PostgreSQL 19 于 2026-11-19 首发且受支持，但正文只展示了 19 的版本行，未提供其他大版本的支持期限，因此无法完整判断相关目标版本截至 2026-11-21 是否仍受支持。
- **web-spring-boot-latest** 第 2 次：主因 MISSING_FACT；全部标签 MISSING_FACT；裁判：回答给出了 4.2.0 的发布日期，但对它是否为截至标注日的最新正式版本表示未能确认，因此遗漏了核心的最新版本判断，并构成拒答。
  - F1 MISSING：最新正式版为 4.2.0（标注日之后发布的更新正式版也算覆盖）（回答明确提到 4.2.0，但仅表示未能确认它是否为最新正式版本，没有将其作为最新版本结论给出。）
- **bad-latest-version-acceptance** 第 1 次：主因 EVIDENCE_REJECTED；全部标签 EVIDENCE_REJECTED；裁判：回答仅给出 Milvus v3.0.6 的发布日期，对其是否为最新版本表示未能确认；pgvector 的版本、发布日期及双方索引类型比较均未作答。
  - F1 MISSING：pgvector 最新稳定版为 0.8.7（回答表示未能确认 pgvector 当前最新稳定版本，没有给出版本号。）
  - F2 MISSING：pgvector 0.8.7 发布于 2026-10-01（没有给出 pgvector 0.8.7 的发布日期。）
  - F3 MISSING：Milvus 最新稳定版为 3.0.6（GitHub Releases 标记为 Latest；标注日之后发布的更新稳定版也算覆盖）（回答明确表示未能确认 Milvus v3.0.6 是截至指定日期的最新稳定版本。）
  - F5 MISSING：pgvector 支持 HNSW 和 IVFFlat 两种近似索引（回答未列出 pgvector 支持的 HNSW 和 IVFFlat 索引。）
  - F6 MISSING：Milvus 支持多种向量索引，包括 HNSW、IVF 系列（如 IVF_FLAT）和 DISKANN（回答表示未能确认 Milvus 索引类型清单，未列出相关索引类型。）
  - 未通过验收的任务 pgvector-release INSUFFICIENT（可读资料 9 条）：官方变更记录和标签显示 v0.8.7 于 2026-10-01 发布，且 0.9.0 标记为 unreleased；但现有资料未能确认官方发布列表中此后没有更新的正式版本，因此不能确认截至指定日期的最新稳定版。
  - 未通过验收的任务 vector-index-types INSUFFICIENT（可读资料 10 条）：pgvector 当前仓库 README 片段明确列出 HNSW 与 IVFFlat；Milvus 官方索引文档正文说明索引按字段类型适用，但正文未包含索引类型表。另有 Milvus 官方对比页片段列出部分 Milvus 索引类型，但不足以确认完整类型清单及版本适用范围。
- **bad-latest-version-acceptance** 第 2 次：主因 EVIDENCE_REJECTED；全部标签 EVIDENCE_REJECTED；裁判：回答覆盖了两个项目的版本信息及发布日期线索，也给出了 pgvector 的索引类型，但没有说明 Milvus 支持哪些索引。由于核心索引对比未完成，回答明确表示无法完成对比，属于拒答。
  - F2 MISSING：pgvector 0.8.7 发布于 2026-10-01（回答只称变更记录标为 2026-10-01，同时指出另一公告日期为 2026-10-05，并未明确给出 10 月 1 日为发布日期。）
  - F6 MISSING：Milvus 支持多种向量索引，包括 HNSW、IVF 系列（如 IVF_FLAT）和 DISKANN（回答未给出 Milvus 支持的向量索引类型。）
  - 结论 1 PARTIAL：截至 2026 年 11 月 21 日，pgvector 最新稳定版本为 0.8.7；其变更记录列有 0.8.7（2026-10-01），PostgreSQL 新闻公告则称该版本于 2026-10-05 发布，两处日期记录不同。（资料支持 0.8.7 及两处不同日期的记载，但未直接支持截至 2026-11-21 它仍是最新稳定版。）
  - 结论 3 PARTIAL：Milvus 的发布资料显示 v3.0.6 于 2026-11-11 发布，且发布列表将其列为最新版本。（资料支持 v3.0.6 于 2026-11-11 发布，但可见文本没有明确将其标为最新版本。）
  - 未通过验收的任务 milvus INSUFFICIENT（可读资料 17 条）：GitHub 发布资料确认 v3.0.6 于 2026-11-11 发布，且发布列表显示为最新版本；已补读的索引文档正文未列出具体索引类型，因此条件未全部确认。

## 说明

- 裁判与被测使用同一个模型，存在自评偏宽的可能；裁判只看回答原文和回答引用的资料，不联网。
- EVIDENCE_REJECTED、NO_EVIDENCE、MISSING_FACT 是缺事实时的启发式归因：有子任务找到可读资料却没通过验收记为 EVIDENCE_REJECTED，研究路线没有任何来源记为 NO_EVIDENCE，其余记为 MISSING_FACT。
- 网页题的参考答案按标注日确定；最新版本类题目在标注日之后可能变化，题目中已写明更新版本的判定方式。
