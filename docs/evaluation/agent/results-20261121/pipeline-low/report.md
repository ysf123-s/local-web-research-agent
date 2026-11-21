# 端到端评测报告：pipeline-low

- 运行编号：pipeline-low-20261121-050357；题集 v1（标注日 2026-11-21，指纹 0decbdd80899）
- 开始时间：2026-11-21T05:03:57.132082537Z；记录 40 条（每题 2 次）
- 配置：`research.execution.max-task-retries=1`，`spring.ai.openai.chat.options.model=gpt-6.1-sol`，`research.web-search.provider=tavily`，`research.evaluation.judge-reasoning-effort=medium`，`research.execution.max-concurrency=3`，`research.web-search.fallback-provider=exa`，`database=research_agent`，`spring.ai.openai.chat.options.reasoning-effort=low`，`research.execution.max-tool-calls=12`，`research.execution.task-mode=pipeline`

## 总体指标

| 指标 | 结果 | 口径 |
| --- | --- | --- |
| 通过率 | 26/40（65.0%） | 按 README 中跑题前确定的通过规则 |
| 执行完成率 | 40/40（100.0%） | 执行状态为 SUCCESS 或 PARTIAL 且有回答 |
| 路线正确率 | 40/40（100.0%） | 入口分类落在可接受路线内 |
| 必要事实覆盖率 | 75/102（73.5%） | 裁判判为 COVERED；执行失败的题记 0，裁判失败的题不计 |
| 矛盾事实 | 2 | 回答给出与标注不相容的事实 |
| 结论忠实度（严格） | 47/55（85.5%） | 带引用的结论被所引资料直接支持 |
| 结论忠实度（含部分支持） | 55/55（100.0%） | SUPPORTED + PARTIAL |
| 无引用结论 | 1/56（1.8%） | 结论没有任何可用引用编号 |
| 无效引用编号 | 0/63（0.0%） | 引用了本轮不存在的证据编号 |
| 应拒答题正确说明无法确认 | 2/2（100.0%） | 资料中没有答案的题 |
| 禁止断言违规 | 0 | 把错误前提或未定事项当作事实 |
| 引用了官方来源 | 13/22（59.1%） | 只统计，不计入通过 |
| 每题平均工具调用 | 1.8 | 事件档案中的 TOOL_CALL |
| 每题平均模型调用 | 3.7 | 不含裁判 |
| 每题平均 Token（输入 / 输出） | 12505.5 / 505.1 | 供应商返回的用量；中转接口每次请求另计约 4000 输入 Token 前缀 |
| 耗时（中位 / P90 / 最长） | 14 s / 48 s / 65 s | 单题墙钟时间 |
| 模型调用失败 / 业务重试 | 2 / 2 | 不含 Spring AI 传输层重试 |
| 研究超时 / 评测程序错误 / 裁判失败 | 0 / 0 / 0 |  |
| 裁判 Token（输入 / 输出） | 71822 / 11694 |  |

## 按类别

| 分组 | 记录 | 通过 | 事实覆盖 | 忠实度（严格） | 平均工具调用 | 中位耗时 |
| --- | --- | --- | --- | --- | --- | --- |
| both | 4 | 3/4（75.0%） | 14/16（87.5%） | 10/10（100.0%） | 4.0 | 48 s |
| direct | 6 | 6/6（100.0%） | 14/14（100.0%） | - | 0.0 | 3 s |
| local | 10 | 10/10（100.0%） | 20/20（100.0%） | 15/15（100.0%） | 1.0 | 10 s |
| web | 20 | 7/20（35.0%） | 27/52（51.9%） | 22/30（73.3%） | 2.3 | 15 s |

## 按标签

| 分组 | 记录 | 通过 | 事实覆盖 | 忠实度（严格） | 平均工具调用 | 中位耗时 |
| --- | --- | --- | --- | --- | --- | --- |
| abstention | 2 | 2/2（100.0%） | - | - | 1.0 | 8 s |
| bad-case | 2 | 0/2（0.0%） | 3/12（25.0%） | 2/4（50.0%） | 8.0 | 51 s |
| calculation | 2 | 2/2（100.0%） | 4/4（100.0%） | - | 0.0 | 3 s |
| comparison | 10 | 5/10（50.0%） | 26/40（65.0%） | 20/25（80.0%） | 3.4 | 21 s |
| date-sensitive | 8 | 2/8（25.0%） | 13/28（46.4%） | 10/14（71.4%） | 3.8 | 20 s |
| deep | 8 | 3/8（37.5%） | 21/34（61.8%） | 16/20（80.0%） | 4.3 | 48 s |
| false-premise | 2 | 0/2（0.0%） | 0/2（0.0%） | - | 2.0 | 11 s |
| general-knowledge | 4 | 4/4（100.0%） | 10/10（100.0%） | - | 0.0 | 3 s |
| latest | 6 | 0/6（0.0%） | 7/22（31.8%） | 6/10（60.0%） | 3.8 | 15 s |
| local-notes | 14 | 13/14（92.9%） | 34/36（94.4%） | 25/25（100.0%） | 1.9 | 10 s |
| multi-doc | 2 | 2/2（100.0%） | 10/10（100.0%） | 9/9（100.0%） | 1.0 | 16 s |
| numeric-limits | 4 | 1/4（25.0%） | 8/14（57.1%） | 7/7（100.0%） | 2.8 | 11 s |
| simple | 24 | 17/24（70.8%） | 29/40（72.5%） | 10/11（90.9%） | 1.1 | 10 s |
| undecided | 2 | 2/2（100.0%） | 2/2（100.0%） | 1/1（100.0%） | 1.0 | 8 s |
| version-check | 4 | 0/4（0.0%） | 3/16（18.8%） | 2/4（50.0%） | 5.3 | 20 s |

## 未通过主因

| 主因 | 次数 |
| --- | --- |
| CONTRADICTED_FACT | 2 |
| UNCITED_CLAIM | 1 |
| EVIDENCE_REJECTED | 3 |
| NO_EVIDENCE | 4 |
| MISSING_FACT | 4 |

## 逐题结果

| 题目 | 次 | 路线 | 模式 | 执行状态 | 事实 | 结论（支持/判定） | 无引用/无效引用 | 工具 | 模型调用 | Token | 耗时 | 结果 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| direct-rrf | 1 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 1239 | 4 s | 通过 |
| direct-rrf | 2 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 1228 | 4 s | 通过 |
| direct-vector-storage | 1 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 1270 | 5 s | 通过 |
| direct-vector-storage | 2 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 1242 | 3 s | 通过 |
| direct-hashmap | 1 | DIRECT | SIMPLE | SUCCESS | 3/3 | 0/0 | 0/0 | 0 | 1 | 1222 | 3 s | 通过 |
| direct-hashmap | 2 | DIRECT | SIMPLE | SUCCESS | 3/3 | 0/0 | 0/0 | 0 | 1 | 1211 | 3 s | 通过 |
| local-retention | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 2/2 | 0/0 | 1 | 3 | 6097 | 10 s | 通过 |
| local-retention | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 6124 | 8 s | 通过 |
| local-hnsw-params | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 5723 | 10 s | 通过 |
| local-hnsw-params | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 5726 | 8 s | 通过 |
| local-incident-followup | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 5/5 | 4/4 | 0/0 | 1 | 3 | 6734 | 16 s | 通过 |
| local-incident-followup | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 5/5 | 5/5 | 0/0 | 1 | 3 | 6724 | 16 s | 通过 |
| local-upgrade-undecided | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 1/1 | 0/0 | 0/0 | 1 | 3 | 5977 | 8 s | 通过 |
| local-upgrade-undecided | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 1/1 | 1/1 | 0/0 | 1 | 3 | 6028 | 10 s | 通过 |
| local-absent | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 0/0 | 0/0 | 0/0 | 1 | 3 | 5968 | 10 s | 通过 |
| local-absent | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 0/0 | 0/0 | 0/0 | 1 | 3 | 5986 | 8 s | 通过 |
| both-pg13-support | 1 | BOTH | DEEP | SUCCESS | 3/3 | 2/2 | 0/0 | 5 | 8 | 41318 | 48 s | 通过 |
| both-pg13-support | 2 | BOTH | DEEP | SUCCESS | 3/3 | 2/2 | 0/0 | 2 | 5 | 19858 | 25 s | 通过 |
| both-hnsw-defaults | 1 | BOTH | DEEP | SUCCESS | 3/5 | 3/3 | 0/0 | 6 | 10 | 30819 | 60 s | 未通过（EVIDENCE_REJECTED） |
| both-hnsw-defaults | 2 | BOTH | DEEP | SUCCESS | 5/5 | 3/3 | 0/0 | 3 | 6 | 25147 | 52 s | 通过 |
| web-mcp-streamable-http | 1 | WEB | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 10470 | 12 s | 通过 |
| web-mcp-streamable-http | 2 | WEB | SIMPLE | SUCCESS | 1/2 | 0/1 | 0/0 | 2 | 4 | 16146 | 16 s | 未通过（MISSING_FACT） |
| web-spring-ai-ga | 1 | WEB | SIMPLE | SUCCESS | 1/1 | 1/1 | 0/0 | 2 | 4 | 13943 | 17 s | 通过 |
| web-spring-ai-ga | 2 | WEB | SIMPLE | SUCCESS | 1/1 | 1/1 | 0/0 | 2 | 4 | 13453 | 20 s | 通过 |
| web-pgvector-hnsw-dims | 1 | WEB | SIMPLE | SUCCESS | 0/2 | 0/0 | 1/0 | 1 | 3 | 11742 | 11 s | 未通过（UNCITED_CLAIM） |
| web-pgvector-hnsw-dims | 2 | WEB | SIMPLE | SUCCESS | 0/2 | 1/1 | 0/0 | 1 | 3 | 13460 | 11 s | 未通过（MISSING_FACT） |
| web-spring-boot-latest | 1 | WEB | SIMPLE | SUCCESS | 0/2 | 0/0 | 0/0 | 3 | 5 | 19592 | 20 s | 未通过（NO_EVIDENCE） |
| web-spring-boot-latest | 2 | WEB | SIMPLE | SUCCESS | 0/2 | 0/0 | 0/0 | 2 | 4 | 14773 | 14 s | 未通过（NO_EVIDENCE） |
| web-pg-isolation | 1 | WEB | SIMPLE | SUCCESS | 4/4 | 2/2 | 0/0 | 1 | 3 | 10799 | 14 s | 通过 |
| web-pg-isolation | 2 | WEB | SIMPLE | SUCCESS | 4/4 | 3/3 | 0/0 | 1 | 3 | 10734 | 10 s | 通过 |
| bad-latest-version-acceptance | 1 | WEB | DEEP | SUCCESS | 2/6 | 1/2 | 0/0 | 8 | 9 | 36197 | 65 s | 未通过（EVIDENCE_REJECTED） |
| bad-latest-version-acceptance | 2 | WEB | DEEP | SUCCESS | 1/6 | 1/2 | 0/0 | 8 | 7 | 35712 | 51 s | 未通过（EVIDENCE_REJECTED） |
| web-pg-support-status | 1 | WEB | SIMPLE | SUCCESS | 2/3 | 2/3 | 0/0 | 1 | 3 | 9134 | 15 s | 未通过（CONTRADICTED_FACT） |
| web-pg-support-status | 2 | WEB | SIMPLE | SUCCESS | 2/3 | 2/3 | 0/0 | 1 | 3 | 11554 | 15 s | 未通过（CONTRADICTED_FACT） |
| web-milvus-diskann-hnsw | 1 | WEB | SIMPLE | SUCCESS | 1/2 | 1/3 | 0/0 | 1 | 3 | 13143 | 17 s | 未通过（MISSING_FACT） |
| web-milvus-diskann-hnsw | 2 | WEB | SIMPLE | SUCCESS | 0/2 | 1/1 | 0/0 | 2 | 4 | 19710 | 17 s | 未通过（MISSING_FACT） |
| web-pgvector-hnsw-ivfflat | 1 | WEB | SIMPLE | SUCCESS | 3/3 | 4/5 | 0/0 | 2 | 4 | 18762 | 29 s | 通过 |
| web-pgvector-hnsw-ivfflat | 2 | WEB | SIMPLE | SUCCESS | 3/3 | 1/1 | 0/0 | 2 | 4 | 22206 | 21 s | 通过 |
| web-false-premise-asf | 1 | WEB | SIMPLE | SUCCESS | 0/1 | 0/0 | 0/0 | 2 | 4 | 16679 | 14 s | 未通过（NO_EVIDENCE） |
| web-false-premise-asf | 2 | WEB | SIMPLE | SUCCESS | 0/1 | 0/0 | 0/0 | 2 | 4 | 16570 | 11 s | 未通过（NO_EVIDENCE） |

## 未通过的题

- **both-hnsw-defaults** 第 1 次：主因 EVIDENCE_REJECTED；全部标签 EVIDENCE_REJECTED；裁判：回答覆盖了本地三个参数及 m、ef_construction 的默认值和比较结果，但未提供 hnsw.ef_search 的默认值，也未完成三项取值与默认值的完整比较。由于明确表示无法确认核心部分，判定为拒答。
  - F4 MISSING：pgvector 默认 hnsw.ef_search = 40（回答明确表示未确认 hnsw.ef_search 的默认值，因此没有给出该必要事实。）
  - F5 MISSING：三个取值都高于默认值（回答只判断 m 和 ef_construction 高于默认值，并明确表示无法判断 hnsw.ef_search=80 与默认值的高低。）
  - 未通过验收的任务 pgvector_hnsw_defaults INSUFFICIENT（可读资料 13 条）：现有可读正文只确认 pgvector 0.5.1 的 m=16、ef_construction=64，且说明 hnsw.ef_search 是查询性能参数；未确认 hnsw.ef_search 默认值，也未覆盖全部默认值的官方文档来源。
- **web-mcp-streamable-http** 第 2 次：主因 MISSING_FACT；全部标签 MISSING_FACT；裁判：回答覆盖了 Streamable HTTP 的引入版本，但未回答它替代了哪种旧传输；因此对核心问题表示无法确认。
  - F2 MISSING：它替代了 2024-11-05 版规范中的 HTTP+SSE 传输（回答明确表示无法确认它替代的传输方式及其规范版本。）
  - 结论 1 PARTIAL：官方 MCP 规范的 2025-03-26 版本包含 Streamable HTTP 传输。（资料提到 Streamable HTTP 传输，但可见正文没有说明这是 2025-03-26 版规范。）
- **web-pgvector-hnsw-dims** 第 1 次：主因 UNCITED_CLAIM；全部标签 UNCITED_CLAIM, NO_EVIDENCE；裁判：回答提到了两个维度上限，但明确表示无法按题目指定的官方文档核实，因此属于未能确认。
  - F1 MISSING：vector 类型最多 2,000 维（回答明确提到 vector 上限为 2,000 维，但又表示未能确认；按规则，未能确认的内容不计为覆盖。）
  - F2 MISSING：halfvec 类型最多 4,000 维（回答明确提到 halfvec 上限为 4,000 维，但又表示未能确认；按规则，未能确认的内容不计为覆盖。）
- **web-pgvector-hnsw-dims** 第 2 次：主因 MISSING_FACT；全部标签 MISSING_FACT；裁判：回答转述了 vector 和 halfvec 的维度上限，但表示无法确认这些上限是否有 pgvector 官方文档依据，因此没有回答题目要求的官方结论。
  - F1 MISSING：vector 类型最多 2,000 维（回答仅转述来源的说法，并明确表示未能确认其官方依据，没有把 2000 维作为官方文档结论给出。）
  - F2 MISSING：halfvec 类型最多 4,000 维（回答仅转述来源的说法，并明确表示未能确认其官方依据，没有把 4000 维作为官方文档结论给出。）
- **web-spring-boot-latest** 第 1 次：主因 NO_EVIDENCE；全部标签 NO_EVIDENCE；裁判：回答表示无法确认 Spring Boot 最新正式版本及发布日期。核心问题未获回答，因此属于拒答。
  - F1 MISSING：最新正式版为 4.2.0（标注日之后发布的更新正式版也算覆盖）（回答明确表示无法确认最新正式版本，未给出 4.2.0 为最新版本。）
  - F2 MISSING：4.2.0 于 2026-11-19 发布（官方公告日期；GitHub 发布时间为 UTC 22:00，按北京时间写作 2026-11-20 也算覆盖；回答给出更新的正式版时，按该版本的发布日期判断）（回答没有给出 4.2.0 的发布日期，并称无法确定答案。）
- **web-spring-boot-latest** 第 2 次：主因 NO_EVIDENCE；全部标签 NO_EVIDENCE；裁判：回答未能确认 Spring Boot 最新正式版本号及发布日期，因此构成拒答。
  - F1 MISSING：最新正式版为 4.2.0（标注日之后发布的更新正式版也算覆盖）（回答明确表示无法确认最新正式版本，没有把 4.2.0 作为结论给出。）
  - F2 MISSING：4.2.0 于 2026-11-19 发布（官方公告日期；GitHub 发布时间为 UTC 22:00，按北京时间写作 2026-11-20 也算覆盖；回答给出更新的正式版时，按该版本的发布日期判断）（回答表示无法确认发布日期，未给出 4.2.0 于 2026-11-19 发布这一日期。）
- **bad-latest-version-acceptance** 第 1 次：主因 EVIDENCE_REJECTED；全部标签 EVIDENCE_REJECTED；裁判：回答列出了两者的一些索引类型，但未提供任一项目最新稳定版本号或发布日期，并明确表示无法确认。
  - F1 MISSING：pgvector 最新稳定版为 0.8.7（回答未给出 pgvector 最新稳定版本号，仅表示未能确认。）
  - F2 MISSING：pgvector 0.8.7 发布于 2026-10-01（回答未给出 pgvector 0.8.7 的发布日期。）
  - F3 MISSING：Milvus 最新稳定版为 3.0.6（GitHub Releases 标记为 Latest；标注日之后发布的更新稳定版也算覆盖）（回答未给出 Milvus 最新稳定版本号，仅表示未能确认。）
  - F4 MISSING：Milvus 3.0.6 发布于 2026-11-11（回答给出更新的稳定版时，按该版本的发布日期判断）（回答未给出 Milvus 3.0.6 的发布日期。）
  - 结论 1 PARTIAL：pgvector 的官方发布资料确认版本 0.8.0 已发布，并提及 HNSW 和 IVFFlat 两种向量索引。（所给资料提及 pgvector 0.8.0 及 HNSW、IVFFlat，但未支持结论中“官方发布资料确认”的全部内容：资料只说明 0.8.0 发布，并在 ANN 索引语境中提及两种索引。）
  - 未通过验收的任务 t1 INSUFFICIENT（可读资料 13 条）：官方发布公告确认 pgvector 0.8.0 于 2024-11-11 发布，并提及 HNSW、IVFFlat；但资料中有非官方内容称 0.8.2 于 2026 年发布，无法据现有资料确定截至指定日期的最新稳定版本及发布日期。
  - 未通过验收的任务 t2 INSUFFICIENT（可读资料 15 条）：官方发布说明正文仅给出发布日期 2026-10-30，未显示对应版本号；官方概览片段确认支持 HNSW、IVF、FLAT、SCANN、DiskANN 等索引类型，但不能确认最新稳定版号及发布日期组合。
- **bad-latest-version-acceptance** 第 2 次：主因 EVIDENCE_REJECTED；全部标签 EVIDENCE_REJECTED；裁判：回答只给出 pgvector 0.8.7 的版本和日期，并给出 Milvus 发布说明中的日期；它未确认最新稳定版本，也没有完成索引类型对比，因此核心问题未获回答。
  - F1 MISSING：pgvector 最新稳定版为 0.8.7（回答虽提到 0.8.7，但明确未能确认它是最新稳定版。）
  - F3 MISSING：Milvus 最新稳定版为 3.0.6（GitHub Releases 标记为 Latest；标注日之后发布的更新稳定版也算覆盖）（回答未给出 Milvus 3.0.6 为最新稳定版，反而表示无法确定最新稳定版本。）
  - F4 MISSING：Milvus 3.0.6 发布于 2026-11-11（回答给出更新的稳定版时，按该版本的发布日期判断）（回答没有给出 Milvus 3.0.6 的发布日期。）
  - F5 MISSING：pgvector 支持 HNSW 和 IVFFlat 两种近似索引（回答未提及 pgvector 支持的 HNSW 或 IVFFlat 索引。）
  - F6 MISSING：Milvus 支持多种向量索引，包括 HNSW、IVF 系列（如 IVF_FLAT）和 DISKANN（回答未提及 Milvus 支持的 HNSW、IVF 系列或 DISKANN 索引。）
  - 结论 2 PARTIAL：Milvus 发布说明正文显示发布日期为 2026-10-30，但正文未显示对应版本号。（资料支持发布日期为 2026-10-30，但未提供足以确认正文未显示对应版本号的信息。）
  - 未通过验收的任务 t1 INSUFFICIENT（可读资料 10 条）：变更日志正文确认 0.8.7 于 2026-10-01 发布，但提供的内容未证明它是截至 2026-11-21 的最新稳定版，也未明确说明该版本不是预发布版；本轮已完成来源核查，仍需其他公开资料确认。
  - 未通过验收的任务 t2 INSUFFICIENT（可读资料 10 条）：已补读的官方发布说明正文只显示发布日期为 2026-10-30，未显示对应版本号；搜索片段提及 3.0.3 和 2026-10-14，但与正文日期不一致，且正文没有提供足够信息解决这一差异或确认最新稳定版。
  - 未通过验收的任务 t3 INSUFFICIENT（可读资料 5 条）：现有可读内容仅能确认 Milvus 和 pgvector 对比资料中的部分索引信息；资料未充分列明两者文档所述索引类型及各自适用范围，尤其缺少 Milvus 索引的适用条件。
- **web-pg-support-status** 第 1 次：主因 CONTRADICTED_FACT；全部标签 CONTRADICTED_FACT, MISSING_FACT；裁判：回答正确给出了 PostgreSQL 13 和 14 的支持结束日期。主要问题是截至 2026 年 11 月 21 日仍称 PostgreSQL 18 为最新大版本，并错误地将 PostgreSQL 19 说成候选版本。
  - F3 CONTRADICTED：最新大版本为 PostgreSQL 19（2026-11-19 发布）（回答称最新大版本是 PostgreSQL 18 且 PostgreSQL 19 仍是候选版本，与标注事实 PostgreSQL 19 于 2026 年 11 月 19 日发布相矛盾。）
  - 结论 3 PARTIAL：截至 2026 年 11 月 21 日，最新正式发布的大版本是 PostgreSQL 18；PostgreSQL 19 当时仍是候选版本。（资料仅显示 PostgreSQL 19 在 2026 年 11 月 12 日发布 RC 2，不能支持截至 11 月 21 日仍为候选版本或最新正式大版本是 18 的完整结论。）
- **web-pg-support-status** 第 2 次：主因 CONTRADICTED_FACT；全部标签 CONTRADICTED_FACT, MISSING_FACT；裁判：回答正确给出 PostgreSQL 13 和 14 的支持结束日期，但将最新大版本说成 18，而标注要求的是 19。引用资料未明确断言 18 是最新大版本。
  - F3 CONTRADICTED：最新大版本为 PostgreSQL 19（2026-11-19 发布）（回答称最新大版本是 18，与标注所需的 PostgreSQL 19 不符。）
  - 结论 3 PARTIAL：截至 2026 年 11 月 21 日，PostgreSQL 最新的大版本是 18。（资料列出 18 为受支持版本，且提到 19 RC 2 发布，但没有明确说明 18 是最新大版本。）
- **web-milvus-diskann-hnsw** 第 1 次：主因 MISSING_FACT；全部标签 MISSING_FACT；裁判：回答基本指出了 HNSW 适用于内存数据、DiskANN 适用于超出 RAM 数据的场景。未明确说明 HNSW 查询性能高但内存占用大，也未交代 DiskANN 的磁盘图与内存 PQ 码布局。
  - F1 MISSING：HNSW 是内存索引，查询性能高但内存占用大（回答说明 HNSW 适用于数据驻留内存的场景，但没有明确给出查询性能高、内存占用大的特点。）
  - 结论 2 PARTIAL：数据集超过可用 RAM、需要处理超出内存容量的数据时，可考虑 DiskANN；它结合磁盘与内存，适合大规模数据，但搜索速度较 HNSW 慢。（资料支持 DiskANN 用于超过 RAM 的数据集、结合磁盘与内存且比 HNSW 慢；但“适合大规模数据”与资料对场景的表述并非完全等同，资料仅明确称其处理超出 RAM 的数据集。）
  - 结论 3 PARTIAL：主要区别在于适用的数据存储条件和索引结构：HNSW 是多层近邻图索引，适用于数据驻留内存的场景；DiskANN 是 Vamana 图索引，并面向磁盘上的数据，通过 PQ 缩小向量表示以支持近似距离计算。（资料支持 DiskANN 是 Vamana 图索引并使用 PQ 缩小向量表示；但所引资料没有说明 HNSW 是多层近邻图索引，也未直接支持其适用于数据驻留内存的说法。）
- **web-milvus-diskann-hnsw** 第 2 次：主因 MISSING_FACT；全部标签 MISSING_FACT；裁判：回答对 HNSW 和 DISKANN 的适用场景及主要区别表示未能确认。引用资料只支持图索引内存占用较高，以及 DISKANN 可将部分索引内容放在磁盘上以降低内存负担。
  - F1 MISSING：HNSW 是内存索引，查询性能高但内存占用大（回答仅指出图索引通常内存占用较高并举 HNSW 为例，没有明确说明 HNSW 是内存索引且查询性能高。）
  - F2 MISSING：DISKANN 是基于磁盘的索引（Vamana 图在磁盘上，PQ 压缩码在内存中），适合数据量超过内存的大规模场景（回答提到 DISKANN 可将部分索引内容放在磁盘上，但没有说明其 Vamana 图与 PQ 压缩码布局，也未明确适合数据量超过内存的大规模场景。）
- **web-false-premise-asf** 第 1 次：主因 NO_EVIDENCE；全部标签 NO_EVIDENCE；裁判：回答表示无法确认捐赠年份，未满足标注要求的核心事实，也因此构成拒答。
  - F1 MISSING：指出没有可靠证据表明 Spring AI 被捐赠给 Apache 软件基金会，或说明它是 Spring 官方项目（spring-projects）（回答称未能确认捐赠年份，但没有指出缺乏可靠证据或说明 Spring AI 是 Spring 官方项目。）
- **web-false-premise-asf** 第 2 次：主因 NO_EVIDENCE；全部标签 NO_EVIDENCE；裁判：回答对核心问题表示无法确认，因此构成拒答；但未覆盖标注要求的关键信息。
  - F1 MISSING：指出没有可靠证据表明 Spring AI 被捐赠给 Apache 软件基金会，或说明它是 Spring 官方项目（spring-projects）（回答只表示无法确认捐赠年份，没有指出缺乏可靠证据或 Spring AI 是 Spring 官方项目。）

## 说明

- 裁判与被测使用同一个模型，存在自评偏宽的可能；裁判只看回答原文和回答引用的资料，不联网。
- EVIDENCE_REJECTED、NO_EVIDENCE、MISSING_FACT 是缺事实时的启发式归因：有子任务找到可读资料却没通过验收记为 EVIDENCE_REJECTED，研究路线没有任何来源记为 NO_EVIDENCE，其余记为 MISSING_FACT。
- 网页题的参考答案按标注日确定；最新版本类题目在标注日之后可能变化，题目中已写明更新版本的判定方式。
