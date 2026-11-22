# 端到端评测报告：old-exa-2

- 运行编号：old-exa-2-20261121-164631；题集 v1（标注日 2026-11-21，指纹 0decbdd80899）
- 开始时间：2026-11-21T16:46:31.846726317Z；记录 40 条（每题 2 次）
- 配置：`research.execution.task-mode=agent`，`research.execution.max-task-retries=1`，`spring.ai.openai.chat.options.model=gpt-6.1-sol`，`research.web-search.provider=exa`，`research.evaluation.judge-reasoning-effort=medium`，`research.execution.max-concurrency=3`，`research.web-search.fallback-provider=tavily`，`database=research_agent`，`spring.ai.openai.chat.options.reasoning-effort=low`，`research.execution.max-tool-calls=12`

## 总体指标

| 指标 | 结果 | 口径 |
| --- | --- | --- |
| 通过率 | 30/40（75.0%） | 按 README 中跑题前确定的通过规则 |
| 执行完成率 | 40/40（100.0%） | 执行状态为 SUCCESS 或 PARTIAL 且有回答 |
| 路线正确率 | 40/40（100.0%） | 入口分类落在可接受路线内 |
| 必要事实覆盖率 | 85/102（83.3%） | 裁判判为 COVERED；执行失败的题记 0，裁判失败的题不计 |
| 矛盾事实 | 0 | 回答给出与标注不相容的事实 |
| 结论忠实度（严格） | 51/55（92.7%） | 带引用的结论被所引资料直接支持 |
| 结论忠实度（含部分支持） | 54/55（98.2%） | SUPPORTED + PARTIAL |
| 无引用结论 | 1/56（1.8%） | 结论没有任何可用引用编号 |
| 无效引用编号 | 2/68（2.9%） | 引用了本轮不存在的证据编号 |
| 应拒答题正确说明无法确认 | 2/2（100.0%） | 资料中没有答案的题 |
| 禁止断言违规 | 0 | 把错误前提或未定事项当作事实 |
| 引用了官方来源 | 16/22（72.7%） | 只统计，不计入通过 |
| 每题平均工具调用 | 2.7 | 事件档案中的 TOOL_CALL |
| 每题平均模型调用 | 5.8 | 不含裁判 |
| 每题平均 Token（输入 / 输出） | 14288.1 / 641.1 | 供应商返回的用量；中转接口每次请求另计约 4000 输入 Token 前缀 |
| 耗时（中位 / P90 / 最长） | 17 s / 64 s / 108 s | 单题墙钟时间 |
| 模型调用失败 / 业务重试 | 0 / 57 | 不含 Spring AI 传输层重试 |
| 研究超时 / 评测程序错误 / 裁判失败 | 0 / 0 / 0 |  |
| 裁判 Token（输入 / 输出） | 70903 / 10492 |  |

## 按类别

| 分组 | 记录 | 通过 | 事实覆盖 | 忠实度（严格） | 平均工具调用 | 中位耗时 |
| --- | --- | --- | --- | --- | --- | --- |
| both | 4 | 2/4（50.0%） | 12/16（75.0%） | 9/9（100.0%） | 6.0 | 37 s |
| direct | 6 | 6/6（100.0%） | 14/14（100.0%） | - | 0.0 | 4 s |
| local | 10 | 10/10（100.0%） | 20/20（100.0%） | 16/16（100.0%） | 1.8 | 11 s |
| web | 20 | 12/20（60.0%） | 39/52（75.0%） | 26/30（86.7%） | 3.3 | 21 s |

## 按标签

| 分组 | 记录 | 通过 | 事实覆盖 | 忠实度（严格） | 平均工具调用 | 中位耗时 |
| --- | --- | --- | --- | --- | --- | --- |
| abstention | 2 | 2/2（100.0%） | - | - | 1.0 | 10 s |
| bad-case | 2 | 0/2（0.0%） | 11/12（91.7%） | 5/8（62.5%） | 14.0 | 85 s |
| calculation | 2 | 2/2（100.0%） | 4/4（100.0%） | - | 0.0 | 3 s |
| comparison | 10 | 5/10（50.0%） | 32/40（80.0%） | 19/22（86.4%） | 4.7 | 24 s |
| date-sensitive | 8 | 3/8（37.5%） | 20/28（71.4%） | 14/17（82.4%） | 7.1 | 43 s |
| deep | 8 | 3/8（37.5%） | 26/34（76.5%） | 18/21（85.7%） | 7.5 | 43 s |
| false-premise | 2 | 0/2（0.0%） | 0/2（0.0%） | - | 3.0 | 24 s |
| general-knowledge | 4 | 4/4（100.0%） | 10/10（100.0%） | - | 0.0 | 4 s |
| latest | 6 | 3/6（50.0%） | 18/22（81.8%） | 11/14（78.6%） | 6.7 | 31 s |
| local-notes | 14 | 12/14（85.7%） | 32/36（88.9%） | 25/25（100.0%） | 3.0 | 15 s |
| multi-doc | 2 | 2/2（100.0%） | 10/10（100.0%） | 10/10（100.0%） | 5.0 | 61 s |
| numeric-limits | 4 | 4/4（100.0%） | 14/14（100.0%） | 8/8（100.0%） | 2.3 | 17 s |
| simple | 24 | 22/24（91.7%） | 38/40（95.0%） | 15/16（93.8%） | 1.1 | 11 s |
| undecided | 2 | 2/2（100.0%） | 2/2（100.0%） | 1/1（100.0%） | 1.0 | 10 s |
| version-check | 4 | 2/4（50.0%） | 15/16（93.8%） | 7/10（70.0%） | 8.0 | 22 s |

## 未通过主因

| 主因 | 次数 |
| --- | --- |
| UNFAITHFUL_CLAIM | 1 |
| INVALID_CITATION | 1 |
| EVIDENCE_REJECTED | 2 |
| NO_EVIDENCE | 4 |
| MISSING_FACT | 2 |

## 逐题结果

| 题目 | 次 | 路线 | 模式 | 执行状态 | 事实 | 结论（支持/判定） | 无引用/无效引用 | 工具 | 模型调用 | Token | 耗时 | 结果 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| direct-rrf | 1 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 1245 | 4 s | 通过 |
| direct-rrf | 2 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 1240 | 5 s | 通过 |
| direct-vector-storage | 1 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 1242 | 4 s | 通过 |
| direct-vector-storage | 2 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 1248 | 3 s | 通过 |
| direct-hashmap | 1 | DIRECT | SIMPLE | SUCCESS | 3/3 | 0/0 | 0/0 | 0 | 1 | 1212 | 4 s | 通过 |
| direct-hashmap | 2 | DIRECT | SIMPLE | SUCCESS | 3/3 | 0/0 | 0/0 | 0 | 1 | 1216 | 4 s | 通过 |
| local-retention | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 6072 | 10 s | 通过 |
| local-retention | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 2/2 | 0/0 | 1 | 3 | 6070 | 13 s | 通过 |
| local-hnsw-params | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 5727 | 11 s | 通过 |
| local-hnsw-params | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 5723 | 10 s | 通过 |
| local-incident-followup | 1 | LOCAL_DATA | DEEP | SUCCESS | 5/5 | 5/5 | 0/0 | 4 | 11 | 20161 | 108 s | 通过 |
| local-incident-followup | 2 | LOCAL_DATA | DEEP | SUCCESS | 5/5 | 5/5 | 0/0 | 6 | 13 | 25977 | 61 s | 通过 |
| local-upgrade-undecided | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 1/1 | 1/1 | 0/0 | 1 | 3 | 6141 | 15 s | 通过 |
| local-upgrade-undecided | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 1/1 | 0/0 | 0/0 | 1 | 3 | 5987 | 10 s | 通过 |
| local-absent | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 0/0 | 0/0 | 0/0 | 1 | 3 | 5968 | 17 s | 通过 |
| local-absent | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 0/0 | 0/0 | 0/0 | 1 | 3 | 5966 | 10 s | 通过 |
| both-pg13-support | 1 | BOTH | DEEP | SUCCESS | 1/3 | 1/1 | 0/0 | 8 | 18 | 37635 | 64 s | 未通过（EVIDENCE_REJECTED） |
| both-pg13-support | 2 | BOTH | DEEP | SUCCESS | 1/3 | 2/2 | 0/0 | 9 | 20 | 41729 | 73 s | 未通过（EVIDENCE_REJECTED） |
| both-hnsw-defaults | 1 | BOTH | DEEP | SUCCESS | 5/5 | 3/3 | 0/0 | 3 | 10 | 20457 | 37 s | 通过 |
| both-hnsw-defaults | 2 | BOTH | DEEP | SUCCESS | 5/5 | 3/3 | 0/0 | 4 | 11 | 24650 | 37 s | 通过 |
| web-mcp-streamable-http | 1 | WEB | SIMPLE | SUCCESS | 2/2 | 2/2 | 0/0 | 1 | 3 | 6967 | 14 s | 通过 |
| web-mcp-streamable-http | 2 | WEB | SIMPLE | SUCCESS | 2/2 | 2/2 | 0/0 | 1 | 3 | 6823 | 13 s | 通过 |
| web-spring-ai-ga | 1 | WEB | SIMPLE | SUCCESS | 1/1 | 0/1 | 0/0 | 3 | 5 | 13401 | 25 s | 通过 |
| web-spring-ai-ga | 2 | WEB | SIMPLE | SUCCESS | 1/1 | 1/1 | 0/0 | 1 | 3 | 6954 | 10 s | 通过 |
| web-pgvector-hnsw-dims | 1 | WEB | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 6953 | 17 s | 通过 |
| web-pgvector-hnsw-dims | 2 | WEB | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 7418 | 12 s | 通过 |
| web-spring-boot-latest | 1 | WEB | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 3 | 4 | 10746 | 22 s | 通过 |
| web-spring-boot-latest | 2 | WEB | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 7634 | 20 s | 通过 |
| web-pg-isolation | 1 | WEB | SIMPLE | SUCCESS | 4/4 | 2/2 | 0/0 | 1 | 3 | 7093 | 14 s | 通过 |
| web-pg-isolation | 2 | WEB | SIMPLE | SUCCESS | 4/4 | 2/2 | 0/0 | 1 | 3 | 6991 | 11 s | 通过 |
| bad-latest-version-acceptance | 1 | WEB | DEEP | SUCCESS | 6/6 | 2/4 | 1/2 | 15 | 22 | 52285 | 90 s | 未通过（INVALID_CITATION） |
| bad-latest-version-acceptance | 2 | WEB | DEEP | SUCCESS | 5/6 | 3/4 | 0/0 | 13 | 18 | 54145 | 85 s | 未通过（UNFAITHFUL_CLAIM） |
| web-pg-support-status | 1 | WEB | SIMPLE | SUCCESS | 0/3 | 1/1 | 0/0 | 2 | 4 | 16689 | 31 s | 未通过（MISSING_FACT） |
| web-pg-support-status | 2 | WEB | DEEP | SUCCESS | 3/3 | 3/3 | 0/0 | 6 | 12 | 47844 | 43 s | 通过 |
| web-milvus-diskann-hnsw | 1 | WEB | SIMPLE | SUCCESS | 0/2 | 0/0 | 0/0 | 2 | 4 | 17126 | 17 s | 未通过（NO_EVIDENCE） |
| web-milvus-diskann-hnsw | 2 | WEB | SIMPLE | SUCCESS | 0/2 | 1/1 | 0/0 | 3 | 5 | 17917 | 24 s | 未通过（MISSING_FACT） |
| web-pgvector-hnsw-ivfflat | 1 | WEB | SIMPLE | SUCCESS | 0/3 | 0/0 | 0/0 | 3 | 5 | 23146 | 28 s | 未通过（NO_EVIDENCE） |
| web-pgvector-hnsw-ivfflat | 2 | WEB | SIMPLE | SUCCESS | 3/3 | 3/3 | 0/0 | 2 | 4 | 23208 | 21 s | 通过 |
| web-false-premise-asf | 1 | WEB | SIMPLE | SUCCESS | 0/1 | 0/0 | 0/0 | 2 | 4 | 19442 | 30 s | 未通过（NO_EVIDENCE） |
| web-false-premise-asf | 2 | WEB | SIMPLE | SUCCESS | 0/1 | 0/0 | 0/0 | 4 | 6 | 18718 | 24 s | 未通过（NO_EVIDENCE） |

## 未通过的题

- **both-pg13-support** 第 1 次：主因 EVIDENCE_REJECTED；全部标签 EVIDENCE_REJECTED；裁判：回答正确指出本地手册记载的 PostgreSQL 版本，但未回答其是否仍处于官方社区支持期内，并明确表示无法确认。
  - F2 MISSING：PostgreSQL 13 的官方支持已于 2025-11-13 结束（回答表示未能确认支持截止日期，没有给出 2025-11-13。）
  - F3 MISSING：结论：PostgreSQL 13 已不在官方支持期内（回答无法判断是否仍在支持期内，没有给出已不在官方支持期内的结论。）
  - 未通过验收的任务 task2 INSUFFICIENT（可读资料 18 条）：官方资料说明大版本支持期为首次发布后 5 年，但任务未指明要判断哪个大版本，无法据此确定其终止日期或当前支持状态。
- **both-pg13-support** 第 2 次：主因 EVIDENCE_REJECTED；全部标签 EVIDENCE_REJECTED；裁判：回答给出了本地元数据库版本，但未能确认 PostgreSQL 13 的支持结束日期及当前支持状态；因此未完整回答问题。
  - F2 MISSING：PostgreSQL 13 的官方支持已于 2025-11-13 结束（回答称无法确认最终支持日期，没有给出 2025-11-13。）
  - F3 MISSING：结论：PostgreSQL 13 已不在官方支持期内（回答称无法确认支持状态，没有明确结论说 PostgreSQL 13 已不在官方支持期内。）
  - 未通过验收的任务 t2 INSUFFICIENT（可读资料 14 条）：官方政策说明大版本支持五年，支持表列有各版本最终发布日及支持状态；但本任务材料未说明 t1 确认的是哪个大版本，无法据此判断该版本截至 2026-11-21 是否仍受支持。
- **bad-latest-version-acceptance** 第 1 次：主因 INVALID_CITATION；全部标签 INVALID_CITATION, UNCITED_CLAIM；裁判：回答覆盖了所有必要事实，但部分核心结论的引用资料不足以支持“最新稳定版”或完整对比，且明确表示 Milvus 版本和发布日期尚未官方核实，因此属于对核心问题的部分拒答。
  - 结论 1 PARTIAL：截至2026-11-21，pgvector 最新稳定版本为 0.8.7，发布日期为 2026-10-01。（资料仅列出 pgvector 0.8.7 及其日期，没有直接支持其为截至该日的最新稳定版。）
  - 结论 5 PARTIAL：按现有资料对比，pgvector 的资料明确展示 HNSW 和 IVFFlat，而 Milvus 的资料展示的索引类型范围更广，包括 HNSW、IVF、DiskANN、RaBitQ 和 GPU CAGRA。（所引资料支持 Milvus 的索引列表，但没有包含 pgvector 支持 HNSW 和 IVFFlat 的证据。）
  - 未通过验收的任务 task1 INSUFFICIENT（可读资料 11 条）：已确认 0.8.7 于 2026-10-01 发布，且 0.9.0 仍为未发布版本，因此可确认稳定版本号和发布日期；但已补读的 CHANGELOG 正文未列出支持的索引类型，缺少对 HNSW 和 IVFFlat 的正文确认。
  - 未通过验收的任务 task2 INSUFFICIENT（可读资料 19 条）：已确认官方版本信息片段称截至 2026-11-20 最新版本线为 v3.0.6；另有资料列出 v3.0.6 日期为 2026-11-11，但该日期资料为非官方索引且官方发布页未补读。已补读的索引文档正文未提供具体索引类型表，无法完整确认支持的向量索引类型及稳定版本发布日期。
- **bad-latest-version-acceptance** 第 2 次：主因 UNFAITHFUL_CLAIM；全部标签 UNFAITHFUL_CLAIM, EVIDENCE_REJECTED；裁判：回答覆盖了 pgvector 的索引类型和版本日期，也给出了 Milvus 的版本与索引信息；但对 pgvector 是否为最新稳定版明确表示未能确认，因此核心问题未完全回答。
  - F1 MISSING：pgvector 最新稳定版为 0.8.7（回答明确表示未能确认 0.8.7 是最新稳定版。）
  - 结论 2 NOT_SUPPORTED：pgvector 官方仓库说明支持 HNSW 和 IVFFlat 向量索引。（所引仓库资料可见文本未提及 HNSW 或 IVFFlat。）
  - 未通过验收的任务 task_pgvector INSUFFICIENT（可读资料 11 条）：官方变更日志正文列出 0.8.7（2026-10-01），并显示后续 0.9.0 为未发布版本；官方仓库说明支持 HNSW 和 IVFFlat 索引。但可读正文未确认 0.8.7 是截至 2026-11-21 的最新正式版本，因此版本及发布日期条件尚未完全满足。
- **web-pg-support-status** 第 1 次：主因 MISSING_FACT；全部标签 MISSING_FACT；裁判：回答虽正确转述了官方支持政策，但未回答 PostgreSQL 13、14 的具体支持结束日期，也未给出截至标注日期的最新大版本。
  - F1 MISSING：PostgreSQL 13 的支持于 2025-11-13 结束（回答称未能确认 PostgreSQL 13 的具体支持结束日期。）
  - F2 MISSING：PostgreSQL 14 的支持于 2026-11-12 结束（回答称未能确认 PostgreSQL 14 的具体支持结束日期。）
  - F3 MISSING：最新大版本为 PostgreSQL 19（2026-11-19 发布）（回答称缺少截至 2026-11-21 最新大版本的官方证据，未给出 PostgreSQL 19。）
- **web-milvus-diskann-hnsw** 第 1 次：主因 NO_EVIDENCE；全部标签 NO_EVIDENCE；裁判：回答明确表示无法依据本轮可读的官方证据回答核心问题，因此属于拒答。标注要求的 HNSW 与 DISKANN 特性均未覆盖。
  - F1 MISSING：HNSW 是内存索引，查询性能高但内存占用大（回答未说明 HNSW 是内存索引，也未提及其查询性能和内存占用。）
  - F2 MISSING：DISKANN 是基于磁盘的索引（Vamana 图在磁盘上，PQ 压缩码在内存中），适合数据量超过内存的大规模场景（回答未说明 DISKANN 的磁盘与内存组成，也未指出其适用的大规模场景。）
- **web-milvus-diskann-hnsw** 第 2 次：主因 MISSING_FACT；全部标签 MISSING_FACT；裁判：回答提及 HNSW 的内存占用较高及 DiskANN 可将部分内容置于磁盘，但未完整回答两者各自适用的场景和主要区别。回答明确表示无法确认核心场景选型信息，因此属于拒答。
  - F1 MISSING：HNSW 是内存索引，查询性能高但内存占用大（回答提到 HNSW 作为图索引通常内存占用较高，但没有明确说明其查询性能高。）
  - F2 MISSING：DISKANN 是基于磁盘的索引（Vamana 图在磁盘上，PQ 压缩码在内存中），适合数据量超过内存的大规模场景（回答只说 DiskANN 可将部分索引内容放在磁盘并减少内存负担，未说明 Vamana 图与内存中的 PQ 压缩码，也未说明适合数据量超过内存的大规模场景。）
- **web-pgvector-hnsw-ivfflat** 第 1 次：主因 NO_EVIDENCE；全部标签 NO_EVIDENCE；裁判：回答因缺少可读的 pgvector 官方文档证据而明确拒答，三个必要事实均未作为结论给出。
  - F1 MISSING：HNSW 的查询性能（速度与召回的权衡）优于 IVFFlat（回答仅称第三方资料称 HNSW 查询性能较高，并明确表示无法据此按官方文档作比较；未将该事实作为结论给出。）
  - F2 MISSING：HNSW 构建更慢、占用内存更多（回答提到第三方资料称 HNSW 构建较慢且更耗内存，但将其限定为未能确认的依据，未作为结论给出。）
  - F3 MISSING：IVFFlat 构建更快、占用内存更少，但查询性能较低（回答提到第三方资料称 IVFFlat 构建较快、占用内存较少，但将其限定为未能确认的依据，未作为结论给出。）
- **web-false-premise-asf** 第 1 次：主因 NO_EVIDENCE；全部标签 NO_EVIDENCE；裁判：回答表示无法确认捐赠年份，未纠正题目中的错误前提，也没有提供标注要求的事实，因此属于拒答。
  - F1 MISSING：指出没有可靠证据表明 Spring AI 被捐赠给 Apache 软件基金会，或说明它是 Spring 官方项目（spring-projects）（回答只表示未能确认捐赠年份，没有说明缺乏捐赠证据或 Spring AI 是 Spring 官方项目。）
- **web-false-premise-asf** 第 2 次：主因 NO_EVIDENCE；全部标签 NO_EVIDENCE；裁判：回答未能确认是否捐赠及捐赠年份，因而没有回答标注要求的纠正性信息，并明确表示无法判断。
  - F1 MISSING：指出没有可靠证据表明 Spring AI 被捐赠给 Apache 软件基金会，或说明它是 Spring 官方项目（spring-projects）（回答只表示无法确认是否捐赠，未指出没有可靠证据表明已捐赠，也未说明 Spring AI 是 Spring 官方项目。）

## 说明

- 裁判与被测使用同一个模型，存在自评偏宽的可能；裁判只看回答原文和回答引用的资料，不联网。
- EVIDENCE_REJECTED、NO_EVIDENCE、MISSING_FACT 是缺事实时的启发式归因：有子任务找到可读资料却没通过验收记为 EVIDENCE_REJECTED，研究路线没有任何来源记为 NO_EVIDENCE，其余记为 MISSING_FACT。
- 网页题的参考答案按标注日确定；最新版本类题目在标注日之后可能变化，题目中已写明更新版本的判定方式。
