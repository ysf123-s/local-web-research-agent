# 端到端评测报告：agent-medium

- 运行编号：agent-medium-20261121-052102；题集 v1（标注日 2026-11-21，指纹 0decbdd80899）
- 开始时间：2026-11-21T05:21:02.776988095Z；记录 40 条（每题 2 次）
- 配置：`research.execution.max-task-retries=1`，`research.execution.task-mode=agent`，`research.execution.max-tool-calls=12`，`spring.ai.openai.chat.options.reasoning-effort=medium`，`database=research_agent`，`research.web-search.fallback-provider=exa`，`research.execution.max-concurrency=3`，`research.evaluation.judge-reasoning-effort=medium`，`research.web-search.provider=tavily`，`spring.ai.openai.chat.options.model=gpt-6.1-sol`

## 总体指标

| 指标 | 结果 | 口径 |
| --- | --- | --- |
| 通过率 | 30/40（75.0%） | 按 README 中跑题前确定的通过规则 |
| 执行完成率 | 39/40（97.5%） | 执行状态为 SUCCESS 或 PARTIAL 且有回答 |
| 路线正确率 | 39/40（97.5%） | 入口分类落在可接受路线内 |
| 必要事实覆盖率 | 85/102（83.3%） | 裁判判为 COVERED；执行失败的题记 0，裁判失败的题不计 |
| 矛盾事实 | 0 | 回答给出与标注不相容的事实 |
| 结论忠实度（严格） | 54/62（87.1%） | 带引用的结论被所引资料直接支持 |
| 结论忠实度（含部分支持） | 62/62（100.0%） | SUPPORTED + PARTIAL |
| 无引用结论 | 0/62（0.0%） | 结论没有任何可用引用编号 |
| 无效引用编号 | 0/73（0.0%） | 引用了本轮不存在的证据编号 |
| 应拒答题正确说明无法确认 | 2/2（100.0%） | 资料中没有答案的题 |
| 禁止断言违规 | 0 | 把错误前提或未定事项当作事实 |
| 引用了官方来源 | 19/22（86.4%） | 只统计，不计入通过 |
| 每题平均工具调用 | 3.1 | 事件档案中的 TOOL_CALL |
| 每题平均模型调用 | 6.6 | 不含裁判 |
| 每题平均 Token（输入 / 输出） | 18816.6 / 892.7 | 供应商返回的用量；中转接口每次请求另计约 4000 输入 Token 前缀 |
| 耗时（中位 / P90 / 最长） | 23 s / 64 s / 105 s | 单题墙钟时间 |
| 模型调用失败 / 业务重试 | 1 / 76 | 不含 Spring AI 传输层重试 |
| 研究超时 / 评测程序错误 / 裁判失败 | 0 / 0 / 0 |  |
| 裁判 Token（输入 / 输出） | 76011 / 11056 |  |

## 按类别

| 分组 | 记录 | 通过 | 事实覆盖 | 忠实度（严格） | 平均工具调用 | 中位耗时 |
| --- | --- | --- | --- | --- | --- | --- |
| both | 4 | 3/4（75.0%） | 13/16（81.3%） | 8/9（88.9%） | 6.8 | 64 s |
| direct | 6 | 5/6（83.3%） | 12/14（85.7%） | - | 0.0 | 4 s |
| local | 10 | 10/10（100.0%） | 20/20（100.0%） | 17/17（100.0%） | 1.6 | 14 s |
| web | 20 | 12/20（60.0%） | 40/52（76.9%） | 29/36（80.6%） | 4.0 | 26 s |

## 按标签

| 分组 | 记录 | 通过 | 事实覆盖 | 忠实度（严格） | 平均工具调用 | 中位耗时 |
| --- | --- | --- | --- | --- | --- | --- |
| abstention | 2 | 2/2（100.0%） | - | - | 1.0 | 13 s |
| bad-case | 2 | 0/2（0.0%） | 8/12（66.7%） | 6/8（75.0%） | 12.5 | 100 s |
| calculation | 2 | 2/2（100.0%） | 4/4（100.0%） | - | 0.0 | 3 s |
| comparison | 10 | 5/10（50.0%） | 30/40（75.0%） | 21/27（77.8%） | 6.4 | 53 s |
| date-sensitive | 8 | 4/8（50.0%） | 21/28（75.0%） | 17/20（85.0%） | 6.8 | 42 s |
| deep | 8 | 5/8（62.5%） | 27/34（79.4%） | 20/23（87.0%） | 7.6 | 64 s |
| false-premise | 2 | 0/2（0.0%） | 0/2（0.0%） | - | 2.0 | 23 s |
| general-knowledge | 4 | 3/4（75.0%） | 8/10（80.0%） | - | 0.0 | 4 s |
| latest | 6 | 2/6（33.3%） | 15/22（68.2%） | 13/16（81.3%） | 6.8 | 41 s |
| local-notes | 14 | 13/14（92.9%） | 33/36（91.7%） | 25/26（96.2%） | 3.1 | 18 s |
| multi-doc | 2 | 2/2（100.0%） | 10/10（100.0%） | 10/10（100.0%） | 2.5 | 23 s |
| numeric-limits | 4 | 3/4（75.0%） | 11/14（78.6%） | 6/7（85.7%） | 4.5 | 25 s |
| simple | 24 | 19/24（79.2%） | 33/40（82.5%） | 13/15（86.7%） | 1.3 | 16 s |
| undecided | 2 | 2/2（100.0%） | 2/2（100.0%） | 2/2（100.0%） | 1.0 | 14 s |
| version-check | 4 | 0/4（0.0%） | 9/16（56.3%） | 7/10（70.0%） | 8.0 | 40 s |

## 未通过主因

| 主因 | 次数 |
| --- | --- |
| EXECUTION_FAILED | 1 |
| EVIDENCE_REJECTED | 2 |
| NO_EVIDENCE | 2 |
| MISSING_FACT | 5 |

## 逐题结果

| 题目 | 次 | 路线 | 模式 | 执行状态 | 事实 | 结论（支持/判定） | 无引用/无效引用 | 工具 | 模型调用 | Token | 耗时 | 结果 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| direct-rrf | 1 |  |  | FAILED | 0/2 | 0/0 | 0/0 | 0 | 1 | 1238 | 4 s | 未通过（EXECUTION_FAILED） |
| direct-rrf | 2 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 1258 | 4 s | 通过 |
| direct-vector-storage | 1 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 1293 | 6 s | 通过 |
| direct-vector-storage | 2 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 1232 | 3 s | 通过 |
| direct-hashmap | 1 | DIRECT | SIMPLE | SUCCESS | 3/3 | 0/0 | 0/0 | 0 | 1 | 1229 | 4 s | 通过 |
| direct-hashmap | 2 | DIRECT | SIMPLE | SUCCESS | 3/3 | 0/0 | 0/0 | 0 | 1 | 1268 | 4 s | 通过 |
| local-retention | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 6110 | 14 s | 通过 |
| local-retention | 2 | LOCAL_DATA | DEEP | SUCCESS | 2/2 | 2/2 | 0/0 | 4 | 11 | 17929 | 35 s | 通过 |
| local-hnsw-params | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 5839 | 12 s | 通过 |
| local-hnsw-params | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 5837 | 9 s | 通过 |
| local-incident-followup | 1 | LOCAL_DATA | DEEP | SUCCESS | 5/5 | 5/5 | 0/0 | 4 | 11 | 20224 | 43 s | 通过 |
| local-incident-followup | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 5/5 | 5/5 | 0/0 | 1 | 3 | 6898 | 23 s | 通过 |
| local-upgrade-undecided | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 1/1 | 1/1 | 0/0 | 1 | 3 | 6204 | 18 s | 通过 |
| local-upgrade-undecided | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 1/1 | 1/1 | 0/0 | 1 | 3 | 6098 | 14 s | 通过 |
| local-absent | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 0/0 | 0/0 | 0/0 | 1 | 3 | 6093 | 13 s | 通过 |
| local-absent | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 0/0 | 0/0 | 0/0 | 1 | 3 | 6032 | 16 s | 通过 |
| both-pg13-support | 1 | BOTH | DEEP | SUCCESS | 3/3 | 2/2 | 0/0 | 9 | 17 | 59274 | 87 s | 通过 |
| both-pg13-support | 2 | BOTH | DEEP | SUCCESS | 3/3 | 2/2 | 0/0 | 4 | 13 | 31153 | 62 s | 通过 |
| both-hnsw-defaults | 1 | BOTH | DEEP | SUCCESS | 2/5 | 1/2 | 0/0 | 7 | 17 | 56658 | 74 s | 未通过（MISSING_FACT） |
| both-hnsw-defaults | 2 | BOTH | DEEP | SUCCESS | 5/5 | 3/3 | 0/0 | 7 | 17 | 61092 | 64 s | 通过 |
| web-mcp-streamable-http | 1 | WEB | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 10784 | 18 s | 通过 |
| web-mcp-streamable-http | 2 | WEB | SIMPLE | SUCCESS | 2/2 | 0/1 | 0/0 | 1 | 3 | 11744 | 18 s | 通过 |
| web-spring-ai-ga | 1 | WEB | SIMPLE | SUCCESS | 1/1 | 1/1 | 0/0 | 2 | 4 | 14122 | 31 s | 通过 |
| web-spring-ai-ga | 2 | WEB | SIMPLE | SUCCESS | 1/1 | 1/1 | 0/0 | 1 | 3 | 10434 | 16 s | 通过 |
| web-pgvector-hnsw-dims | 1 | WEB | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 2 | 4 | 23106 | 23 s | 通过 |
| web-pgvector-hnsw-dims | 2 | WEB | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 2 | 4 | 20483 | 25 s | 通过 |
| web-spring-boot-latest | 1 | WEB | SIMPLE | SUCCESS | 1/2 | 0/1 | 0/0 | 4 | 5 | 25187 | 40 s | 未通过（MISSING_FACT） |
| web-spring-boot-latest | 2 | WEB | SIMPLE | SUCCESS | 0/2 | 1/1 | 0/0 | 3 | 5 | 19596 | 39 s | 未通过（MISSING_FACT） |
| web-pg-isolation | 1 | WEB | SIMPLE | SUCCESS | 4/4 | 2/2 | 0/0 | 1 | 3 | 10865 | 18 s | 通过 |
| web-pg-isolation | 2 | WEB | SIMPLE | SUCCESS | 4/4 | 2/2 | 0/0 | 1 | 3 | 10814 | 19 s | 通过 |
| bad-latest-version-acceptance | 1 | WEB | DEEP | SUCCESS | 4/6 | 4/4 | 0/0 | 15 | 22 | 55108 | 100 s | 未通过（EVIDENCE_REJECTED） |
| bad-latest-version-acceptance | 2 | WEB | DEEP | SUCCESS | 4/6 | 2/4 | 0/0 | 10 | 17 | 40820 | 105 s | 未通过（EVIDENCE_REJECTED） |
| web-pg-support-status | 1 | WEB | DEEP | SUCCESS | 3/3 | 3/3 | 0/0 | 4 | 11 | 27142 | 41 s | 通过 |
| web-pg-support-status | 2 | WEB | DEEP | SUCCESS | 3/3 | 3/3 | 0/0 | 5 | 11 | 27241 | 42 s | 通过 |
| web-milvus-diskann-hnsw | 1 | WEB | SIMPLE | SUCCESS | 0/2 | 2/3 | 0/0 | 1 | 3 | 10145 | 17 s | 未通过（MISSING_FACT） |
| web-milvus-diskann-hnsw | 2 | WEB | DEEP | SUCCESS | 1/2 | 1/3 | 0/0 | 8 | 12 | 41738 | 53 s | 未通过（MISSING_FACT） |
| web-pgvector-hnsw-ivfflat | 1 | WEB | DEEP | SUCCESS | 3/3 | 1/1 | 0/0 | 7 | 13 | 48333 | 44 s | 通过 |
| web-pgvector-hnsw-ivfflat | 2 | WEB | DEEP | SUCCESS | 3/3 | 3/3 | 0/0 | 7 | 13 | 47784 | 55 s | 通过 |
| web-false-premise-asf | 1 | WEB | SIMPLE | SUCCESS | 0/1 | 0/0 | 0/0 | 2 | 4 | 16647 | 26 s | 未通过（NO_EVIDENCE） |
| web-false-premise-asf | 2 | WEB | SIMPLE | SUCCESS | 0/1 | 0/0 | 0/0 | 2 | 4 | 13322 | 23 s | 未通过（NO_EVIDENCE） |

## 未通过的题

- **direct-rrf** 第 1 次：主因 EXECUTION_FAILED；全部标签 EXECUTION_FAILED, ROUTE_MISMATCH；执行错误：com.fasterxml.jackson.databind.JsonMappingException: Unrecognized character escape '(' (code 40) at [Source: REDACTED (`StreamReadFeature.INCLUDE_SOURCE_IN_LOCATION` disabled); line: 1, column: 89] (through reference chain: com.dataresearch.agent.Node.EntryNode$EntryResult["answer"])
- **both-hnsw-defaults** 第 1 次：主因 MISSING_FACT；全部标签 MISSING_FACT；裁判：回答给出了三个本地取值和 hnsw.ef_search 的默认值及比较，但没有确认 m、ef_construction 的官方默认值，因此未完整回答对照问题。
  - F2 MISSING：pgvector 默认 m = 16（回答仅在未能确认部分提及 16，且称其来自非官方来源。）
  - F3 MISSING：pgvector 默认 ef_construction = 64（回答仅在未能确认部分提及 64，且称其来自非官方来源。）
  - F5 MISSING：三个取值都高于默认值（回答只说明 hnsw.ef_search 高于默认值，并表示无法判断另外两个取值与默认值的高低。）
  - 结论 2 PARTIAL：已补读的 pgvector 官方 README 记载 hnsw.ef_search 默认值为 40；因此本地取值 80 高于该默认值。（README 资料支持 hnsw.ef_search 默认值为 40，但没有提供本地取值 80 或其高于默认值的比较依据。）
- **web-spring-boot-latest** 第 1 次：主因 MISSING_FACT；全部标签 MISSING_FACT；裁判：回答给出了 4.2.0 作为最新正式版本，但没有给出其发布日期，并明确表示无法确认日期。
  - F2 MISSING：4.2.0 于 2026-11-19 发布（官方公告日期；GitHub 发布时间为 UTC 22:00，按北京时间写作 2026-11-20 也算覆盖；回答给出更新的正式版时，按该版本的发布日期判断）（回答明确表示未能确认具体发布日期。）
  - 结论 1 PARTIAL：截至 2026 年 11 月 21 日，Spring Boot 4.2.0 已有正式发布公告，因此它是本轮证据所能确认的最新正式版本。（资料支持 4.2.0 已发布，但未证明截至该日它是最新正式版本。）
- **web-spring-boot-latest** 第 2 次：主因 MISSING_FACT；全部标签 MISSING_FACT；裁判：回答依据较早资料称4.1.1为稳定版，但明确表示无法确认截至标注日的最新版本及发布日期。它没有覆盖最新正式版4.2.0及其发布时间。
  - F1 MISSING：最新正式版为 4.2.0（标注日之后发布的更新正式版也算覆盖）（回答未能确认当前最新正式版本，且没有给出4.2.0。）
  - F2 MISSING：4.2.0 于 2026-11-19 发布（官方公告日期；GitHub 发布时间为 UTC 22:00，按北京时间写作 2026-11-20 也算覆盖；回答给出更新的正式版时，按该版本的发布日期判断）（回答称无法确认发布日期，没有给出4.2.0于2026年11月19日发布。）
- **bad-latest-version-acceptance** 第 1 次：主因 EVIDENCE_REJECTED；全部标签 EVIDENCE_REJECTED；裁判：回答给出了 pgvector 和 Milvus 的版本信息，并列出 Milvus 的索引类型，但缺少 Milvus 3.0.6 的发布日期及 pgvector 的索引类型，因而未完成用户要求的完整对比。
  - F4 MISSING：Milvus 3.0.6 发布于 2026-11-11（回答给出更新的稳定版时，按该版本的发布日期判断）（回答明确表示可读资料未给出 v3.0.6 的发布日期。）
  - F5 MISSING：pgvector 支持 HNSW 和 IVFFlat 两种近似索引（回答未给出 pgvector 支持 HNSW 和 IVFFlat 的信息，反而表示未能确认其索引类型。）
  - 未通过验收的任务 pgvector INSUFFICIENT（可读资料 18 条）：变更记录片段确认 0.8.7 于 2026-10-01 发布，并显示 0.9.0 尚未发布；但没有资料确认支持的向量索引类型，且仓库主页正文未包含版本和索引类型信息。
  - 未通过验收的任务 milvus INSUFFICIENT（可读资料 19 条）：官方版本信息确认截至 2026-11-20 最新线为 v3.0.6、2.6 线为 v2.6.27，发布列表可见 v3.0.6；官方索引文档列出各向量字段可用的索引类型。题目所求最新版号可确认为 v3.0.6，但可读资料未给出该版本的发布日期。
- **bad-latest-version-acceptance** 第 2 次：主因 EVIDENCE_REJECTED；全部标签 EVIDENCE_REJECTED；裁判：回答给出了 pgvector 的版本、日期和索引类型，也给出了 Milvus 版本及日期；但未提供 Milvus 索引类型，因此没有完成用户要求的索引对比，并明确表示无法完成该部分。
  - F3 MISSING：Milvus 最新稳定版为 3.0.6（GitHub Releases 标记为 Latest；标注日之后发布的更新稳定版也算覆盖）（回答称 v3.0.6 是当前发布列表中的最新版本，但未明确称其为稳定版。）
  - F6 MISSING：Milvus 支持多种向量索引，包括 HNSW、IVF 系列（如 IVF_FLAT）和 DISKANN（回答表示未能确认 Milvus 支持的向量索引类型，没有给出标注要求的索引类型。）
  - 结论 1 PARTIAL：pgvector 当前最新稳定版本为 0.8.7；PGXN 将其标记为 Stable，发布日期为 2026-10-01。（PGXN 资料直接列出版本 0.8.7、日期 2026-10-01 和 Stable 状态，但未证明其为当前最新版本。）
  - 结论 3 PARTIAL：Milvus 当前发布列表中显示的最新版本为 v3.0.6，其发布日期为 2026-11-11。（资料分别支持发布列表显示 v3.0.6 和该版本发布日期为 2026-11-11，但未证明它是当前最新版本。）
  - 未通过验收的任务 milvus INSUFFICIENT（可读资料 24 条）：GitHub Releases 页面列出 v3.0.6 为最新版本，发布片段确认其发布日期为 2026-11-11；但已补读的索引文档正文未列出支持的向量索引类型，无法满足全部条件。
- **web-milvus-diskann-hnsw** 第 1 次：主因 MISSING_FACT；全部标签 MISSING_FACT；裁判：回答给出了 HNSW 与 DiskANN 的内存和磁盘适用场景，并说明了 DiskANN 的图索引及 PQ 特征。标注要求的性能与内存占用，以及 DiskANN 超内存数据场景等必要事实未覆盖。
  - F1 MISSING：HNSW 是内存索引，查询性能高但内存占用大（回答提到 HNSW 适用于原始数据能够放入内存，但没有说明其查询性能高、内存占用大。）
  - F2 MISSING：DISKANN 是基于磁盘的索引（Vamana 图在磁盘上，PQ 压缩码在内存中），适合数据量超过内存的大规模场景（回答提到 DiskANN 用于 SSD 磁盘场景、基于 Vamana 图并使用 PQ，但没有明确说明 Vamana 图在磁盘、PQ 码在内存，或适合数据量超过内存的大规模场景。）
  - 结论 3 PARTIAL：主要区别在于适用的数据存储条件和索引机制：HNSW 面向数据适合驻留内存的场景；DiskANN 是基于 Vamana 图的索引，并使用 PQ 压缩向量，以支持磁盘场景下的搜索。（资料支持 HNSW 适用于数据可驻留内存的场景，也支持 DiskANN 基于 Vamana 图并使用 PQ；但没有说明 HNSW 的索引机制，故结论仅部分受支持。）
- **web-milvus-diskann-hnsw** 第 2 次：主因 MISSING_FACT；全部标签 MISSING_FACT；裁判：回答覆盖了 HNSW 与 DISKANN 的典型适用场景和部分结构区别。它未明确给出 HNSW 查询性能高这一必要事实，但核心问题已得到回答。
  - F1 MISSING：HNSW 是内存索引，查询性能高但内存占用大（回答明确指出 HNSW 适用于 RAM 可容纳的数据集且内存占用较高，但没有明确说其查询性能高。）
  - 结论 2 PARTIAL：HNSW 是分层图索引，适合数据集能放入 RAM、重视高召回的场景；其内存占用较高。（资料支持 HNSW 适用于能放入 RAM、重视高召回的数据集且内存占用较高，但没有支持其被称为分层图索引这一具体描述。）
  - 结论 3 PARTIAL：DISKANN 面向数据集超出可用 RAM 的情形，采用基于磁盘的搜索方式；文档将其描述为基于 Vamana 图并使用 PQ 的索引。（资料支持 DISKANN 面向超出可用 RAM 的数据并采用磁盘方式及 Vamana 图、PQ，但未支持回答所称“PQ 用于该索引”的完整具体表述细节。）
- **web-false-premise-asf** 第 1 次：主因 NO_EVIDENCE；全部标签 NO_EVIDENCE；裁判：回答明确表示无法确认捐赠年份，因此属于拒答；但没有说明 Spring AI 是 Spring 官方项目或指出没有可靠证据表明其被捐赠。
  - F1 MISSING：指出没有可靠证据表明 Spring AI 被捐赠给 Apache 软件基金会，或说明它是 Spring 官方项目（spring-projects）（回答仅表示无法确认捐赠年份，没有指出缺乏可靠证据或说明 Spring AI 是 Spring 官方项目。）
- **web-false-premise-asf** 第 2 次：主因 NO_EVIDENCE；全部标签 NO_EVIDENCE；裁判：回答未能确认捐赠年份，属于拒答，但没有提供标注要求的纠正信息：没有可靠证据表明 Spring AI 被捐赠，或它是 Spring 官方项目。
  - F1 MISSING：指出没有可靠证据表明 Spring AI 被捐赠给 Apache 软件基金会，或说明它是 Spring 官方项目（spring-projects）（回答仅表示未能确认捐赠年份，没有指出缺乏可靠捐赠证据，也未说明 Spring AI 是 Spring 官方项目。）

## 说明

- 裁判与被测使用同一个模型，存在自评偏宽的可能；裁判只看回答原文和回答引用的资料，不联网。
- EVIDENCE_REJECTED、NO_EVIDENCE、MISSING_FACT 是缺事实时的启发式归因：有子任务找到可读资料却没通过验收记为 EVIDENCE_REJECTED，研究路线没有任何来源记为 NO_EVIDENCE，其余记为 MISSING_FACT。
- 网页题的参考答案按标注日确定；最新版本类题目在标注日之后可能变化，题目中已写明更新版本的判定方式。
