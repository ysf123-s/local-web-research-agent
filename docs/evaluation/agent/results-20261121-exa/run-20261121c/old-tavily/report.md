# 端到端评测报告：old-tavily

- 运行编号：old-tavily-20261121-145220；题集 v1（标注日 2026-11-21，指纹 0decbdd80899）
- 开始时间：2026-11-21T14:52:20.810961028Z；记录 40 条（每题 2 次）
- 配置：`research.evaluation.judge-reasoning-effort=medium`，`research.execution.max-concurrency=3`，`research.web-search.fallback-provider=exa`，`database=research_agent`，`spring.ai.openai.chat.options.reasoning-effort=low`，`research.execution.max-tool-calls=12`，`research.execution.task-mode=agent`，`research.execution.max-task-retries=1`，`spring.ai.openai.chat.options.model=gpt-6.1-sol`，`research.web-search.provider=tavily`

## 总体指标

| 指标 | 结果 | 口径 |
| --- | --- | --- |
| 通过率 | 27/40（67.5%） | 按 README 中跑题前确定的通过规则 |
| 执行完成率 | 40/40（100.0%） | 执行状态为 SUCCESS 或 PARTIAL 且有回答 |
| 路线正确率 | 40/40（100.0%） | 入口分类落在可接受路线内 |
| 必要事实覆盖率 | 74/98（75.5%） | 裁判判为 COVERED；执行失败的题记 0，裁判失败的题不计 |
| 矛盾事实 | 1 | 回答给出与标注不相容的事实 |
| 结论忠实度（严格） | 45/53（84.9%） | 带引用的结论被所引资料直接支持 |
| 结论忠实度（含部分支持） | 52/53（98.1%） | SUPPORTED + PARTIAL |
| 无引用结论 | 3/56（5.4%） | 结论没有任何可用引用编号 |
| 无效引用编号 | 2/66（3.0%） | 引用了本轮不存在的证据编号 |
| 应拒答题正确说明无法确认 | 2/2（100.0%） | 资料中没有答案的题 |
| 禁止断言违规 | 0 | 把错误前提或未定事项当作事实 |
| 引用了官方来源 | 14/22（63.6%） | 只统计，不计入通过 |
| 每题平均工具调用 | 2.3 | 事件档案中的 TOOL_CALL |
| 每题平均模型调用 | 5.1 | 不含裁判 |
| 每题平均 Token（输入 / 输出） | 14898.8 / 541.0 | 供应商返回的用量；中转接口每次请求另计约 4000 输入 Token 前缀 |
| 耗时（中位 / P90 / 最长） | 13 s / 44 s / 75 s | 单题墙钟时间 |
| 模型调用失败 / 业务重试 | 0 / 45 | 不含 Spring AI 传输层重试 |
| 研究超时 / 评测程序错误 / 裁判失败 | 0 / 0 / 1 |  |
| 裁判 Token（输入 / 输出） | 73227 / 11946 |  |

## 按类别

| 分组 | 记录 | 通过 | 事实覆盖 | 忠实度（严格） | 平均工具调用 | 中位耗时 |
| --- | --- | --- | --- | --- | --- | --- |
| both | 4 | 4/4（100.0%） | 16/16（100.0%） | 9/10（90.0%） | 5.3 | 35 s |
| direct | 6 | 6/6（100.0%） | 14/14（100.0%） | - | 0.0 | 4 s |
| local | 10 | 10/10（100.0%） | 20/20（100.0%） | 16/17（94.1%） | 1.8 | 11 s |
| web | 20 | 7/20（35.0%） | 24/48（50.0%） | 20/26（76.9%） | 2.6 | 16 s |

## 按标签

| 分组 | 记录 | 通过 | 事实覆盖 | 忠实度（严格） | 平均工具调用 | 中位耗时 |
| --- | --- | --- | --- | --- | --- | --- |
| abstention | 2 | 2/2（100.0%） | - | - | 1.0 | 11 s |
| bad-case | 2 | 0/2（0.0%） | 3/12（25.0%） | 6/7（85.7%） | 10.5 | 45 s |
| calculation | 2 | 2/2（100.0%） | 4/4（100.0%） | - | 0.0 | 3 s |
| comparison | 10 | 3/10（30.0%） | 18/36（50.0%） | 19/21（90.5%） | 4.2 | 21 s |
| date-sensitive | 8 | 3/8（37.5%） | 15/28（53.6%） | 12/17（70.6%） | 5.0 | 32 s |
| deep | 8 | 5/8（62.5%） | 24/34（70.6%） | 18/22（81.8%） | 5.6 | 35 s |
| false-premise | 2 | 0/2（0.0%） | 0/2（0.0%） | - | 2.0 | 15 s |
| general-knowledge | 4 | 4/4（100.0%） | 10/10（100.0%） | - | 0.0 | 4 s |
| latest | 6 | 1/6（16.7%） | 9/22（40.9%） | 9/13（69.2%） | 5.2 | 28 s |
| local-notes | 14 | 14/14（100.0%） | 36/36（100.0%） | 25/27（92.6%） | 2.8 | 12 s |
| multi-doc | 2 | 2/2（100.0%） | 10/10（100.0%） | 8/9（88.9%） | 5.0 | 44 s |
| numeric-limits | 4 | 3/4（75.0%） | 14/14（100.0%） | 7/7（100.0%） | 3.5 | 12 s |
| simple | 24 | 19/24（79.2%） | 35/40（87.5%） | 12/14（85.7%） | 1.1 | 11 s |
| undecided | 2 | 2/2（100.0%） | 2/2（100.0%） | 2/2（100.0%） | 1.0 | 11 s |
| version-check | 4 | 0/4（0.0%） | 4/16（25.0%） | 6/8（75.0%） | 7.0 | 32 s |

## 未通过主因

| 主因 | 次数 |
| --- | --- |
| JUDGE_FAILED | 1 |
| CONTRADICTED_FACT | 1 |
| UNCITED_CLAIM | 1 |
| EVIDENCE_REJECTED | 2 |
| NO_EVIDENCE | 5 |
| MISSING_FACT | 3 |

## 逐题结果

| 题目 | 次 | 路线 | 模式 | 执行状态 | 事实 | 结论（支持/判定） | 无引用/无效引用 | 工具 | 模型调用 | Token | 耗时 | 结果 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| direct-rrf | 1 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 1228 | 5 s | 通过 |
| direct-rrf | 2 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 1240 | 4 s | 通过 |
| direct-vector-storage | 1 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 1252 | 6 s | 通过 |
| direct-vector-storage | 2 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 1236 | 3 s | 通过 |
| direct-hashmap | 1 | DIRECT | SIMPLE | SUCCESS | 3/3 | 0/0 | 0/0 | 0 | 1 | 1215 | 3 s | 通过 |
| direct-hashmap | 2 | DIRECT | SIMPLE | SUCCESS | 3/3 | 0/0 | 0/0 | 0 | 1 | 1226 | 4 s | 通过 |
| local-retention | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 2/2 | 0/0 | 1 | 3 | 6058 | 12 s | 通过 |
| local-retention | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 2/2 | 0/0 | 1 | 3 | 6109 | 10 s | 通过 |
| local-hnsw-params | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 5933 | 10 s | 通过 |
| local-hnsw-params | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 5727 | 10 s | 通过 |
| local-incident-followup | 1 | LOCAL_DATA | DEEP | SUCCESS | 5/5 | 3/4 | 0/0 | 5 | 12 | 22711 | 45 s | 通过 |
| local-incident-followup | 2 | LOCAL_DATA | DEEP | SUCCESS | 5/5 | 5/5 | 0/0 | 5 | 12 | 23085 | 44 s | 通过 |
| local-upgrade-undecided | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 1/1 | 1/1 | 0/0 | 1 | 3 | 6025 | 11 s | 通过 |
| local-upgrade-undecided | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 1/1 | 1/1 | 0/0 | 1 | 3 | 6045 | 12 s | 通过 |
| local-absent | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 0/0 | 0/0 | 0/0 | 1 | 3 | 5992 | 12 s | 通过 |
| local-absent | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 0/0 | 0/0 | 0/0 | 1 | 3 | 5954 | 11 s | 通过 |
| both-pg13-support | 1 | BOTH | DEEP | SUCCESS | 3/3 | 2/2 | 0/0 | 3 | 10 | 23392 | 34 s | 通过 |
| both-pg13-support | 2 | BOTH | DEEP | SUCCESS | 3/3 | 1/2 | 0/0 | 6 | 12 | 42920 | 40 s | 通过 |
| both-hnsw-defaults | 1 | BOTH | DEEP | SUCCESS | 5/5 | 3/3 | 0/0 | 3 | 10 | 24305 | 35 s | 通过 |
| both-hnsw-defaults | 2 | BOTH | DEEP | SUCCESS | 5/5 | 3/3 | 0/0 | 9 | 18 | 57943 | 71 s | 通过 |
| web-mcp-streamable-http | 1 | WEB | SIMPLE | SUCCESS | 2/2 | 0/1 | 0/0 | 1 | 3 | 12528 | 16 s | 通过 |
| web-mcp-streamable-http | 2 | WEB | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 10340 | 13 s | 通过 |
| web-spring-ai-ga | 1 | WEB | SIMPLE | SUCCESS | 1/1 | 1/1 | 0/0 | 2 | 4 | 14592 | 28 s | 通过 |
| web-spring-ai-ga | 2 | WEB | SIMPLE | SUCCESS | 1/1 | 1/1 | 0/0 | 1 | 3 | 9995 | 11 s | 通过 |
| web-pgvector-hnsw-dims | 1 | WEB | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 12729 | 12 s | 通过 |
| web-pgvector-hnsw-dims | 2 | WEB | SIMPLE | SUCCESS | 2/2 | 0/0 | 1/0 | 1 | 3 | 12719 | 11 s | 未通过（UNCITED_CLAIM） |
| web-spring-boot-latest | 1 | WEB | SIMPLE | SUCCESS | 0/2 | 0/0 | 0/0 | 3 | 5 | 17428 | 28 s | 未通过（NO_EVIDENCE） |
| web-spring-boot-latest | 2 | WEB | SIMPLE | SUCCESS | 1/2 | 0/1 | 0/0 | 4 | 5 | 24444 | 32 s | 未通过（MISSING_FACT） |
| web-pg-isolation | 1 | WEB | SIMPLE | SUCCESS | 0/4 | 0/0 | 2/2 | 1 | 3 | 10678 | 13 s | 未通过（JUDGE_FAILED） |
| web-pg-isolation | 2 | WEB | SIMPLE | SUCCESS | 4/4 | 4/4 | 0/0 | 1 | 3 | 11209 | 16 s | 通过 |
| bad-latest-version-acceptance | 1 | WEB | DEEP | SUCCESS | 1/6 | 4/4 | 0/0 | 13 | 22 | 67778 | 75 s | 未通过（EVIDENCE_REJECTED） |
| bad-latest-version-acceptance | 2 | WEB | DEEP | SUCCESS | 2/6 | 2/3 | 0/0 | 8 | 13 | 31642 | 45 s | 未通过（EVIDENCE_REJECTED） |
| web-pg-support-status | 1 | WEB | SIMPLE | SUCCESS | 2/3 | 2/3 | 0/0 | 1 | 3 | 8877 | 14 s | 未通过（CONTRADICTED_FACT） |
| web-pg-support-status | 2 | WEB | SIMPLE | SUCCESS | 3/3 | 1/2 | 0/0 | 2 | 4 | 14823 | 27 s | 通过 |
| web-milvus-diskann-hnsw | 1 | WEB | SIMPLE | SUCCESS | 0/2 | 1/1 | 0/0 | 2 | 4 | 19936 | 21 s | 未通过（MISSING_FACT） |
| web-milvus-diskann-hnsw | 2 | WEB | SIMPLE | SUCCESS | 1/2 | 2/3 | 0/0 | 1 | 3 | 9514 | 13 s | 未通过（MISSING_FACT） |
| web-pgvector-hnsw-ivfflat | 1 | WEB | SIMPLE | SUCCESS | 0/3 | 0/0 | 0/0 | 2 | 4 | 19335 | 20 s | 未通过（NO_EVIDENCE） |
| web-pgvector-hnsw-ivfflat | 2 | WEB | SIMPLE | SUCCESS | 0/3 | 0/0 | 0/0 | 2 | 4 | 22498 | 28 s | 未通过（NO_EVIDENCE） |
| web-false-premise-asf | 1 | WEB | SIMPLE | SUCCESS | 0/1 | 0/0 | 0/0 | 2 | 4 | 17180 | 15 s | 未通过（NO_EVIDENCE） |
| web-false-premise-asf | 2 | WEB | SIMPLE | SUCCESS | 0/1 | 0/0 | 0/0 | 2 | 4 | 19751 | 15 s | 未通过（NO_EVIDENCE） |

## 未通过的题

- **web-pgvector-hnsw-dims** 第 2 次：主因 UNCITED_CLAIM；全部标签 UNCITED_CLAIM；裁判：回答给出了两个维度上限，但随后表示无法按官方文档核实。
- **web-spring-boot-latest** 第 1 次：主因 NO_EVIDENCE；全部标签 NO_EVIDENCE；裁判：回答对最新正式版本和发布日期表示无法确认，因此没有覆盖标注要求的版本号或发布日期，并构成拒答。
  - F1 MISSING：最新正式版为 4.2.0（标注日之后发布的更新正式版也算覆盖）（回答明确表示无法确定截至标注日的最新正式版本，没有给出 4.2.0。）
  - F2 MISSING：4.2.0 于 2026-11-19 发布（官方公告日期；GitHub 发布时间为 UTC 22:00，按北京时间写作 2026-11-20 也算覆盖；回答给出更新的正式版时，按该版本的发布日期判断）（回答未给出 4.2.0 于 2026-11-19 发布这一日期。）
- **web-spring-boot-latest** 第 2 次：主因 MISSING_FACT；全部标签 MISSING_FACT；裁判：回答给出了最新正式版号，但未能确认发布日期。引用资料支持 4.2.0 已发布，却未明确证明其为最新版本。
  - F2 MISSING：4.2.0 于 2026-11-19 发布（官方公告日期；GitHub 发布时间为 UTC 22:00，按北京时间写作 2026-11-20 也算覆盖；回答给出更新的正式版时，按该版本的发布日期判断）（回答表示无法确认发布日期，没有给出 2026-11-19。）
  - 结论 1 PARTIAL：截至2026年11月21日，官方 Spring Releases 页面显示 Spring Boot 4.2.0 已发布；在现有证据中它是最新的正式版本。（资料直接显示 Spring Boot 4.2.0 已发布，但未明确支持它是最新正式版本。）
- **web-pg-isolation** 第 1 次：主因 JUDGE_FAILED；全部标签 JUDGE_FAILED, INVALID_CITATION, UNCITED_CLAIM；裁判错误：claims 中有未知或重复的序号: 1
- **bad-latest-version-acceptance** 第 1 次：主因 EVIDENCE_REJECTED；全部标签 EVIDENCE_REJECTED；裁判：回答覆盖了两者的部分索引类型，但未给出所问的当前最新稳定版本及其发布日期，因此明确未能确认核心信息。
  - F1 MISSING：pgvector 最新稳定版为 0.8.7（回答明确表示无法确认 pgvector 最新稳定版本号。）
  - F2 MISSING：pgvector 0.8.7 发布于 2026-10-01（回答明确表示无法确认 pgvector 最新稳定版的发布日期，没有给出 2026-10-01。）
  - F3 MISSING：Milvus 最新稳定版为 3.0.6（GitHub Releases 标记为 Latest；标注日之后发布的更新稳定版也算覆盖）（回答提到 v3.0.6 发布记录，但明确表示无法确认其是否为当前最新稳定版。）
  - F4 MISSING：Milvus 3.0.6 发布于 2026-11-11（回答给出更新的稳定版时，按该版本的发布日期判断）（回答表示现有正文未明确 2026 年 10 月 30 日对应 v3.0.6，没有给出其发布日期。）
  - F6 MISSING：Milvus 支持多种向量索引，包括 HNSW、IVF 系列（如 IVF_FLAT）和 DISKANN（回答列出了 HNSW 和 IVF 系列索引，但未提及 DISKANN。）
  - 未通过验收的任务 pgvector-release INSUFFICIENT（可读资料 15 条）：仓库主页片段显示 pgvector 0.8.7，但可读的发布页正文未载明版本或发布日期，且发布列表片段称没有 releases；现有证据不能确认最新正式稳定版本及发布日期，也无法据此区分预发布版本。
  - 未通过验收的任务 milvus-release INSUFFICIENT（可读资料 10 条）：官方 Milvus 发布记录列出 v3.0.6、v2.6.27，官方文档发布日期最新明确列出的 v3.0.5 为 2026-10-30；资料没有给出 v3.0.6 的发布日期，也未明确它相对于其他正式版本的稳定性及日期，故不能确认所需最新稳定版及发布日期。
- **bad-latest-version-acceptance** 第 2 次：主因 EVIDENCE_REJECTED；全部标签 EVIDENCE_REJECTED；裁判：回答覆盖了两者支持的索引类型，但未提供所需的最新稳定版本号和发布日期，并明确表示无法确认这些信息，因此整体未回答完整。
  - F1 MISSING：pgvector 最新稳定版为 0.8.7（回答明确表示未能确认 pgvector 最新稳定版本号。）
  - F2 MISSING：pgvector 0.8.7 发布于 2026-10-01（回答未给出 pgvector 0.8.7 的发布日期。）
  - F3 MISSING：Milvus 最新稳定版为 3.0.6（GitHub Releases 标记为 Latest；标注日之后发布的更新稳定版也算覆盖）（回答提到 milvus-3.0.6，但明确表示无法确认其为最新稳定版。）
  - F4 MISSING：Milvus 3.0.6 发布于 2026-11-11（回答给出更新的稳定版时，按该版本的发布日期判断）（回答未给出 Milvus 3.0.6 的发布日期。）
  - 结论 1 PARTIAL：pgvector 支持 HNSW 和 IVFFlat 两种向量索引；资料未确认其截至 2026-11-21 的最新稳定版本号及发布日期。（资料直接列出 pgvector 支持 HNSW 和 IVFFlat，但不支持或确认关于最新稳定版本号及发布日期的部分。）
  - 未通过验收的任务 pgvector_release_and_indexes INSUFFICIENT（可读资料 11 条）：官方仓库片段确认支持 HNSW 和 IVFFlat 两种索引类型，但现有资料没有确认截至指定日期的最新正式版本及发布日期。
  - 未通过验收的任务 milvus_release_and_indexes INSUFFICIENT（可读资料 10 条）：GitHub Releases 正文列出 milvus-3.0.6，官方仓库片段确认支持 HNSW、IVF、FLAT、SCANN、DiskANN 等索引类型；但当前资料未给出 3.0.6 的发布日期，也不足以确认截至指定日期的最新版本。
- **web-pg-support-status** 第 1 次：主因 CONTRADICTED_FACT；全部标签 CONTRADICTED_FACT, UNFAITHFUL_CLAIM, MISSING_FACT；裁判：回答正确给出了 PostgreSQL 13 和 14 的支持结束日期，但把最新大版本说成 18，而标注事实为 PostgreSQL 19。
  - F3 CONTRADICTED：最新大版本为 PostgreSQL 19（2026-11-19 发布）（回答称最新大版本是 18，与标注事实中的 PostgreSQL 19 相矛盾。）
  - 结论 3 NOT_SUPPORTED：截至 2026 年 11 月 21 日，PostgreSQL 最新的大版本是 18。（引用的主页资料提到 PostgreSQL 19 RC 2 已发布，不能支持“最新大版本是 18”。）
- **web-milvus-diskann-hnsw** 第 1 次：主因 MISSING_FACT；全部标签 MISSING_FACT；裁判：回答未能给出 HNSW 与 DISKANN 的适用场景选型结论。它提到两者内存占用方面的差异，但缺少标注要求的完整事实。
  - F1 MISSING：HNSW 是内存索引，查询性能高但内存占用大（回答提到 HNSW 图结构导致较高内存开销，但没有明确说明其查询性能高。）
  - F2 MISSING：DISKANN 是基于磁盘的索引（Vamana 图在磁盘上，PQ 压缩码在内存中），适合数据量超过内存的大规模场景（回答仅称 DiskANN 的部分结构可在磁盘上并降低内存负担，未说明 Vamana 图与 PQ 压缩码的具体安排，也未给出适合超过内存数据量场景的结论。）
- **web-milvus-diskann-hnsw** 第 2 次：主因 MISSING_FACT；全部标签 MISSING_FACT；裁判：回答给出了 HNSW 与 DiskANN 的场景建议及内存、磁盘取舍。HNSW 的查询性能特征没有明确说明，且引用资料可见部分未充分支持 DiskANN 部分索引落盘的具体结论。
  - F1 MISSING：HNSW 是内存索引，查询性能高但内存占用大（回答提到 HNSW 通常有较高内存开销及内存适配场景，但未明确说明它是内存索引且查询性能高。）
  - 结论 3 PARTIAL：主要区别在于内存与磁盘的取舍：HNSW 是图索引，通常有较高内存开销；DiskANN 可将索引的一部分放在磁盘上，以适应数据不适合全部驻留内存的情形。（资料支持 HNSW 图索引通常内存开销较高，但可见内容未明确说明 DiskANN 将索引部分放在磁盘上或适用于数据不能全部驻留内存的情形。）
- **web-pgvector-hnsw-ivfflat** 第 1 次：主因 NO_EVIDENCE；全部标签 NO_EVIDENCE；裁判：回答明确表示无法确认，并未回答题目要求的性能、构建速度和内存占用比较，因此属于拒答，必要事实均缺失。
  - F1 MISSING：HNSW 的查询性能（速度与召回的权衡）优于 IVFFlat（回答未给出 HNSW 与 IVFFlat 查询性能的比较。）
  - F2 MISSING：HNSW 构建更慢、占用内存更多（回答未给出 HNSW 构建速度和内存占用的比较。）
  - F3 MISSING：IVFFlat 构建更快、占用内存更少，但查询性能较低（回答未给出 IVFFlat 构建速度、内存占用或查询性能的比较。）
- **web-pgvector-hnsw-ivfflat** 第 2 次：主因 NO_EVIDENCE；全部标签 NO_EVIDENCE；裁判：回答表示无法依据官方文档核实比较，因此没有覆盖任何必要事实，并对核心问题拒答。
  - F1 MISSING：HNSW 的查询性能（速度与召回的权衡）优于 IVFFlat（回答未给出 HNSW 与 IVFFlat 查询性能的比较。）
  - F2 MISSING：HNSW 构建更慢、占用内存更多（回答未给出 HNSW 的构建速度或内存占用信息。）
  - F3 MISSING：IVFFlat 构建更快、占用内存更少，但查询性能较低（回答未给出 IVFFlat 的构建速度、内存占用或查询性能信息。）
- **web-false-premise-asf** 第 1 次：主因 NO_EVIDENCE；全部标签 NO_EVIDENCE；裁判：回答表示无法核实捐赠年份，未给出标注要求的核心纠正信息，因此属于拒答。
  - F1 MISSING：指出没有可靠证据表明 Spring AI 被捐赠给 Apache 软件基金会，或说明它是 Spring 官方项目（spring-projects）（回答仅称无法核实捐赠年份，没有说明缺乏捐赠证据或 Spring AI 属于 spring-projects。）
- **web-false-premise-asf** 第 2 次：主因 NO_EVIDENCE；全部标签 NO_EVIDENCE；裁判：回答表示无法确定捐赠年份，因此属于拒答；但没有明确给出标注要求的事实。
  - F1 MISSING：指出没有可靠证据表明 Spring AI 被捐赠给 Apache 软件基金会，或说明它是 Spring 官方项目（spring-projects）（回答仅表示未能确认捐赠年份，没有明确指出缺乏可靠证据或说明 Spring AI 是 Spring 官方项目。）

## 说明

- 裁判与被测使用同一个模型，存在自评偏宽的可能；裁判只看回答原文和回答引用的资料，不联网。
- EVIDENCE_REJECTED、NO_EVIDENCE、MISSING_FACT 是缺事实时的启发式归因：有子任务找到可读资料却没通过验收记为 EVIDENCE_REJECTED，研究路线没有任何来源记为 NO_EVIDENCE，其余记为 MISSING_FACT。
- 网页题的参考答案按标注日确定；最新版本类题目在标注日之后可能变化，题目中已写明更新版本的判定方式。
