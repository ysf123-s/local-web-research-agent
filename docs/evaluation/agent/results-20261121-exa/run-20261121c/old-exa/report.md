# 端到端评测报告：old-exa

- 运行编号：old-exa-20261121-151129；题集 v1（标注日 2026-11-21，指纹 0decbdd80899）
- 开始时间：2026-11-21T15:11:29.086111638Z；记录 40 条（每题 2 次）
- 配置：`research.execution.max-concurrency=3`，`research.evaluation.judge-reasoning-effort=medium`，`research.web-search.provider=exa`，`spring.ai.openai.chat.options.model=gpt-6.1-sol`，`research.execution.max-task-retries=1`，`research.execution.task-mode=agent`，`research.execution.max-tool-calls=12`，`spring.ai.openai.chat.options.reasoning-effort=low`，`database=research_agent`，`research.web-search.fallback-provider=tavily`

## 总体指标

| 指标 | 结果 | 口径 |
| --- | --- | --- |
| 通过率 | 34/40（85.0%） | 按 README 中跑题前确定的通过规则 |
| 执行完成率 | 39/40（97.5%） | 执行状态为 SUCCESS 或 PARTIAL 且有回答 |
| 路线正确率 | 39/40（97.5%） | 入口分类落在可接受路线内 |
| 必要事实覆盖率 | 87/102（85.3%） | 裁判判为 COVERED；执行失败的题记 0，裁判失败的题不计 |
| 矛盾事实 | 0 | 回答给出与标注不相容的事实 |
| 结论忠实度（严格） | 60/63（95.2%） | 带引用的结论被所引资料直接支持 |
| 结论忠实度（含部分支持） | 63/63（100.0%） | SUPPORTED + PARTIAL |
| 无引用结论 | 0/63（0.0%） | 结论没有任何可用引用编号 |
| 无效引用编号 | 0/79（0.0%） | 引用了本轮不存在的证据编号 |
| 应拒答题正确说明无法确认 | 2/2（100.0%） | 资料中没有答案的题 |
| 禁止断言违规 | 0 | 把错误前提或未定事项当作事实 |
| 引用了官方来源 | 18/22（81.8%） | 只统计，不计入通过 |
| 每题平均工具调用 | 2.1 | 事件档案中的 TOOL_CALL |
| 每题平均模型调用 | 5.2 | 不含裁判 |
| 每题平均 Token（输入 / 输出） | 10989.1 / 577.7 | 供应商返回的用量；中转接口每次请求另计约 4000 输入 Token 前缀 |
| 耗时（中位 / P90 / 最长） | 13 s / 45 s / 91 s | 单题墙钟时间 |
| 模型调用失败 / 业务重试 | 1 / 46 | 不含 Spring AI 传输层重试 |
| 研究超时 / 评测程序错误 / 裁判失败 | 0 / 0 / 0 |  |
| 裁判 Token（输入 / 输出） | 71218 / 9939 |  |

## 按类别

| 分组 | 记录 | 通过 | 事实覆盖 | 忠实度（严格） | 平均工具调用 | 中位耗时 |
| --- | --- | --- | --- | --- | --- | --- |
| both | 4 | 4/4（100.0%） | 16/16（100.0%） | 10/10（100.0%） | 3.8 | 37 s |
| direct | 6 | 5/6（83.3%） | 12/14（85.7%） | - | 0.0 | 4 s |
| local | 10 | 10/10（100.0%） | 20/20（100.0%） | 18/18（100.0%） | 1.8 | 10 s |
| web | 20 | 15/20（75.0%） | 39/52（75.0%） | 32/35（91.4%） | 2.6 | 16 s |

## 按标签

| 分组 | 记录 | 通过 | 事实覆盖 | 忠实度（严格） | 平均工具调用 | 中位耗时 |
| --- | --- | --- | --- | --- | --- | --- |
| abstention | 2 | 2/2（100.0%） | - | - | 1.0 | 8 s |
| bad-case | 2 | 0/2（0.0%） | 3/12（25.0%） | 3/3（100.0%） | 13.5 | 77 s |
| calculation | 2 | 2/2（100.0%） | 4/4（100.0%） | - | 0.0 | 3 s |
| comparison | 10 | 7/10（70.0%） | 29/40（72.5%） | 22/24（91.7%） | 4.0 | 15 s |
| date-sensitive | 8 | 6/8（75.0%） | 19/28（67.9%） | 15/15（100.0%） | 5.1 | 29 s |
| deep | 8 | 6/8（75.0%） | 25/34（73.5%） | 19/19（100.0%） | 5.5 | 37 s |
| false-premise | 2 | 0/2（0.0%） | 0/2（0.0%） | 1/1（100.0%） | 2.0 | 15 s |
| general-knowledge | 4 | 3/4（75.0%） | 8/10（80.0%） | - | 0.0 | 4 s |
| latest | 6 | 4/6（66.7%） | 13/22（59.1%） | 11/11（100.0%） | 5.5 | 22 s |
| local-notes | 14 | 14/14（100.0%） | 36/36（100.0%） | 28/28（100.0%） | 2.4 | 10 s |
| multi-doc | 2 | 2/2（100.0%） | 10/10（100.0%） | 10/10（100.0%） | 5.0 | 41 s |
| numeric-limits | 4 | 4/4（100.0%） | 14/14（100.0%） | 8/8（100.0%） | 2.5 | 18 s |
| simple | 24 | 21/24（87.5%） | 36/40（90.0%） | 18/19（94.7%） | 1.0 | 10 s |
| undecided | 2 | 2/2（100.0%） | 2/2（100.0%） | 3/3（100.0%） | 1.0 | 10 s |
| version-check | 4 | 2/4（50.0%） | 7/16（43.8%） | 5/5（100.0%） | 7.8 | 29 s |

## 未通过主因

| 主因 | 次数 |
| --- | --- |
| EXECUTION_FAILED | 1 |
| EVIDENCE_REJECTED | 2 |
| NO_EVIDENCE | 1 |
| MISSING_FACT | 2 |

## 逐题结果

| 题目 | 次 | 路线 | 模式 | 执行状态 | 事实 | 结论（支持/判定） | 无引用/无效引用 | 工具 | 模型调用 | Token | 耗时 | 结果 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| direct-rrf | 1 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 1235 | 4 s | 通过 |
| direct-rrf | 2 |  |  | FAILED | 0/2 | 0/0 | 0/0 | 0 | 1 | 1249 | 4 s | 未通过（EXECUTION_FAILED） |
| direct-vector-storage | 1 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 1237 | 4 s | 通过 |
| direct-vector-storage | 2 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 1230 | 3 s | 通过 |
| direct-hashmap | 1 | DIRECT | SIMPLE | SUCCESS | 3/3 | 0/0 | 0/0 | 0 | 1 | 1218 | 4 s | 通过 |
| direct-hashmap | 2 | DIRECT | SIMPLE | SUCCESS | 3/3 | 0/0 | 0/0 | 0 | 1 | 1228 | 6 s | 通过 |
| local-retention | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 2/2 | 0/0 | 1 | 3 | 6101 | 10 s | 通过 |
| local-retention | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 6075 | 10 s | 通过 |
| local-hnsw-params | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 5719 | 10 s | 通过 |
| local-hnsw-params | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 5931 | 10 s | 通过 |
| local-incident-followup | 1 | LOCAL_DATA | DEEP | SUCCESS | 5/5 | 5/5 | 0/0 | 5 | 12 | 22842 | 45 s | 通过 |
| local-incident-followup | 2 | LOCAL_DATA | DEEP | SUCCESS | 5/5 | 5/5 | 0/0 | 5 | 12 | 22897 | 41 s | 通过 |
| local-upgrade-undecided | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 1/1 | 2/2 | 0/0 | 1 | 3 | 6077 | 11 s | 通过 |
| local-upgrade-undecided | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 1/1 | 1/1 | 0/0 | 1 | 3 | 6035 | 10 s | 通过 |
| local-absent | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 0/0 | 0/0 | 0/0 | 1 | 3 | 5962 | 10 s | 通过 |
| local-absent | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 0/0 | 0/0 | 0/0 | 1 | 3 | 5992 | 8 s | 通过 |
| both-pg13-support | 1 | BOTH | DEEP | SUCCESS | 3/3 | 2/2 | 0/0 | 3 | 12 | 21148 | 45 s | 通过 |
| both-pg13-support | 2 | BOTH | DEEP | SUCCESS | 3/3 | 2/2 | 0/0 | 5 | 14 | 28689 | 54 s | 通过 |
| both-hnsw-defaults | 1 | BOTH | DEEP | SUCCESS | 5/5 | 3/3 | 0/0 | 3 | 10 | 20570 | 33 s | 通过 |
| both-hnsw-defaults | 2 | BOTH | DEEP | SUCCESS | 5/5 | 3/3 | 0/0 | 4 | 11 | 25105 | 37 s | 通过 |
| web-mcp-streamable-http | 1 | WEB | SIMPLE | SUCCESS | 2/2 | 2/2 | 0/0 | 1 | 3 | 6838 | 13 s | 通过 |
| web-mcp-streamable-http | 2 | WEB | SIMPLE | SUCCESS | 2/2 | 2/2 | 0/0 | 1 | 3 | 6935 | 16 s | 通过 |
| web-spring-ai-ga | 1 | WEB | SIMPLE | SUCCESS | 1/1 | 0/1 | 0/0 | 3 | 5 | 13455 | 25 s | 通过 |
| web-spring-ai-ga | 2 | WEB | SIMPLE | SUCCESS | 1/1 | 1/1 | 0/0 | 1 | 3 | 7101 | 9 s | 通过 |
| web-pgvector-hnsw-dims | 1 | WEB | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 6936 | 16 s | 通过 |
| web-pgvector-hnsw-dims | 2 | WEB | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 2 | 4 | 13375 | 18 s | 通过 |
| web-spring-boot-latest | 1 | WEB | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 3 | 5 | 13433 | 29 s | 通过 |
| web-spring-boot-latest | 2 | WEB | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 7114 | 16 s | 通过 |
| web-pg-isolation | 1 | WEB | SIMPLE | SUCCESS | 4/4 | 2/2 | 0/0 | 1 | 3 | 7059 | 13 s | 通过 |
| web-pg-isolation | 2 | WEB | SIMPLE | SUCCESS | 4/4 | 2/2 | 0/0 | 1 | 3 | 7063 | 12 s | 通过 |
| bad-latest-version-acceptance | 1 | WEB | DEEP | SUCCESS | 3/6 | 3/3 | 0/0 | 14 | 20 | 50966 | 91 s | 未通过（EVIDENCE_REJECTED） |
| bad-latest-version-acceptance | 2 | WEB | DEEP | SUCCESS | 0/6 | 0/0 | 0/0 | 13 | 27 | 57698 | 77 s | 未通过（EVIDENCE_REJECTED） |
| web-pg-support-status | 1 | WEB | SIMPLE | SUCCESS | 3/3 | 3/3 | 0/0 | 1 | 3 | 7251 | 13 s | 通过 |
| web-pg-support-status | 2 | WEB | SIMPLE | SUCCESS | 3/3 | 3/3 | 0/0 | 1 | 3 | 7588 | 22 s | 通过 |
| web-milvus-diskann-hnsw | 1 | WEB | SIMPLE | SUCCESS | 0/2 | 1/3 | 0/0 | 1 | 3 | 7573 | 15 s | 未通过（MISSING_FACT） |
| web-milvus-diskann-hnsw | 2 | WEB | SIMPLE | SUCCESS | 2/2 | 3/3 | 0/0 | 1 | 3 | 7339 | 18 s | 通过 |
| web-pgvector-hnsw-ivfflat | 1 | WEB | SIMPLE | SUCCESS | 3/3 | 3/3 | 0/0 | 1 | 3 | 7551 | 15 s | 通过 |
| web-pgvector-hnsw-ivfflat | 2 | WEB | SIMPLE | SUCCESS | 3/3 | 2/2 | 0/0 | 1 | 3 | 7300 | 12 s | 通过 |
| web-false-premise-asf | 1 | WEB | SIMPLE | SUCCESS | 0/1 | 0/0 | 0/0 | 2 | 4 | 11891 | 15 s | 未通过（NO_EVIDENCE） |
| web-false-premise-asf | 2 | WEB | SIMPLE | SUCCESS | 0/1 | 1/1 | 0/0 | 2 | 4 | 11667 | 16 s | 未通过（MISSING_FACT） |

## 未通过的题

- **direct-rrf** 第 2 次：主因 EXECUTION_FAILED；全部标签 EXECUTION_FAILED, ROUTE_MISMATCH；执行错误：com.fasterxml.jackson.databind.JsonMappingException: Unrecognized character escape '(' (code 40) at [Source: REDACTED (`StreamReadFeature.INCLUDE_SOURCE_IN_LOCATION` disabled); line: 1, column: 96] (through reference chain: com.dataresearch.agent.Node.EntryNode$EntryResult["answer"])
- **bad-latest-version-acceptance** 第 1 次：主因 EVIDENCE_REJECTED；全部标签 EVIDENCE_REJECTED；裁判：回答给出了 pgvector 的发布日期和索引类型，以及 Milvus 3.0.6 的发布日期，但未确认两者是否为最新稳定版，也未提供 Milvus 的向量索引类型，因此核心对比未完成。
  - F1 MISSING：pgvector 最新稳定版为 0.8.7（回答仅表示无法确认 0.8.7 是否为最新稳定版。）
  - F3 MISSING：Milvus 最新稳定版为 3.0.6（GitHub Releases 标记为 Latest；标注日之后发布的更新稳定版也算覆盖）（回答表示无法确认 3.0.6 是否为 Milvus 最新稳定版。）
  - F6 MISSING：Milvus 支持多种向量索引，包括 HNSW、IVF 系列（如 IVF_FLAT）和 DISKANN（回答未给出 Milvus 支持的向量索引类型。）
  - 未通过验收的任务 pgvector_release INSUFFICIENT（可读资料 18 条）：CHANGELOG正文确认0.8.7于2026-10-01发布，且0.9.0标为未发布；README片段确认该项目支持HNSW和IVFFlat索引。但资料未能充分确认截至2026-11-21没有更新的正式版本，故最新稳定版验收不足。
  - 未通过验收的任务 milvus_release INSUFFICIENT（可读资料 17 条）：已确认Milvus项目发布了3.0.6（2026-11-11），官方文档列出多种向量索引类型；但资料未确认3.0.6为截至2026-11-21的最新稳定版本，且索引文档未明确适用版本，无法完整满足条件。
- **bad-latest-version-acceptance** 第 2 次：主因 EVIDENCE_REJECTED；全部标签 EVIDENCE_REJECTED；裁判：回答表示无法确认两者的版本、发布日期和索引类型，未提供任何必要事实，因此属于明确拒答。
  - F1 MISSING：pgvector 最新稳定版为 0.8.7（回答未给出 pgvector 最新稳定版版本号。）
  - F2 MISSING：pgvector 0.8.7 发布于 2026-10-01（回答未给出 pgvector 0.8.7 的发布日期。）
  - F3 MISSING：Milvus 最新稳定版为 3.0.6（GitHub Releases 标记为 Latest；标注日之后发布的更新稳定版也算覆盖）（回答未给出 Milvus 最新稳定版版本号。）
  - F4 MISSING：Milvus 3.0.6 发布于 2026-11-11（回答给出更新的稳定版时，按该版本的发布日期判断）（回答未给出 Milvus 3.0.6 的发布日期。）
  - F5 MISSING：pgvector 支持 HNSW 和 IVFFlat 两种近似索引（回答未说明 pgvector 支持 HNSW 和 IVFFlat。）
  - F6 MISSING：Milvus 支持多种向量索引，包括 HNSW、IVF 系列（如 IVF_FLAT）和 DISKANN（回答未说明 Milvus 支持的向量索引类型。）
  - 未通过验收的任务 pgvector_release INSUFFICIENT（可读资料 5 条）：PGXN 明确标示 0.8.7 为 Stable，发布日期为 2026-10-01；PostgreSQL 公告确认该版本已发布。现有资料没有足以确认截至 2026-11-21 是否存在更晚正式稳定版的证据，且本任务已用尽补查轮次。
  - 未通过验收的任务 milvus_release INSUFFICIENT（可读资料 5 条）：GitHub Releases 页面列出 Milvus 3.0.6，发布标签片段给出发布日期 2026-11-11；现有公开来源足以确认该版本及日期，但没有明确证明它是截至 2026-11-21 最新稳定版，且本任务已用尽补查轮次。
  - 未通过验收的任务 pgvector_indexes INSUFFICIENT（可读资料 9 条）：检索片段明确列出 HNSW 与 IVFFlat 两种索引，但已补读的仓库主页正文没有呈现索引类型及各自适用范围；不能用片段补写正文未提供的条件，且本任务已用尽补查轮次。
  - 未通过验收的任务 milvus_indexes INSUFFICIENT（可读资料 7 条）：官方文档正文确认索引类型适用范围取决于字段数据类型；API 片段提供了 FLOAT_VECTOR、FLOAT16_VECTOR/BFLOAT16_VECTOR/INT8_VECTOR 与 BINARY_VECTOR 的索引映射，但未补读正文未完整呈现映射表，因此适用范围信息未能完整核实。
- **web-milvus-diskann-hnsw** 第 1 次：主因 MISSING_FACT；全部标签 MISSING_FACT；裁判：回答比较了 HNSW 与 DiskANN 的适用场景及存储取舍。主要缺漏是没有明确给出 HNSW 查询性能高但内存占用大的特点，也未完整表述 DISKANN 的标注事实。
  - F1 MISSING：HNSW 是内存索引，查询性能高但内存占用大（回答说明 HNSW 面向原始向量能放入内存的场景，但没有明确说其查询性能高且内存占用大。）
  - F2 MISSING：DISKANN 是基于磁盘的索引（Vamana 图在磁盘上，PQ 压缩码在内存中），适合数据量超过内存的大规模场景（回答说明 DiskANN 面向数据规模超出内存，并提到图在 NVMe SSD、PQ 码在内存，但未明确说明 Vamana 图及适合大规模场景的完整标注内容。）
  - 结论 1 PARTIAL：HNSW 适合原始向量能够放入内存、重视低延迟或高召回的场景；官方决策表特别指出，原始数据适合内存时可选 HNSW，低 k、高召回时可考虑 HNSW。（资料指出原始数据适合内存时可选 HNSW，并适用于低 k、高召回；但未支持低延迟或这一完整场景表述，故仅部分支持。）
  - 结论 2 PARTIAL：DiskANN 适合原始数据主要存放在 SSD、数据规模超出内存的场景；官方决策表将 SSD 上的磁盘数据与 DiskANN 联系起来，并标注其适用于对延迟敏感的查询。（资料支持原始数据在 SSD 上时推荐 DiskANN，并称其适合对延迟敏感的查询，但没有明确支持数据规模超出内存这一表述。）
- **web-false-premise-asf** 第 1 次：主因 NO_EVIDENCE；全部标签 NO_EVIDENCE；裁判：回答表示无法确认是否捐赠及捐赠年份，未提供标注要求的纠正信息，因此属于拒答。
  - F1 MISSING：指出没有可靠证据表明 Spring AI 被捐赠给 Apache 软件基金会，或说明它是 Spring 官方项目（spring-projects）（回答称无法确认是否捐赠，但没有指出没有可靠证据表明其被捐赠，也没有说明它是 Spring 官方项目。）
- **web-false-premise-asf** 第 2 次：主因 MISSING_FACT；全部标签 MISSING_FACT；裁判：回答未给出捐赠年份，并表示无法确认是否发生过捐赠；也未明确纠正题目中的前提。
  - F1 MISSING：指出没有可靠证据表明 Spring AI 被捐赠给 Apache 软件基金会，或说明它是 Spring 官方项目（spring-projects）（回答表示未能确认是否捐赠及捐赠年份，没有明确指出没有可靠证据或说明这是 Spring 官方项目。）

## 说明

- 裁判与被测使用同一个模型，存在自评偏宽的可能；裁判只看回答原文和回答引用的资料，不联网。
- EVIDENCE_REJECTED、NO_EVIDENCE、MISSING_FACT 是缺事实时的启发式归因：有子任务找到可读资料却没通过验收记为 EVIDENCE_REJECTED，研究路线没有任何来源记为 NO_EVIDENCE，其余记为 MISSING_FACT。
- 网页题的参考答案按标注日确定；最新版本类题目在标注日之后可能变化，题目中已写明更新版本的判定方式。
