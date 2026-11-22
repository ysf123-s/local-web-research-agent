# 端到端评测报告：new-v4

- 运行编号：new-v4-20261122-090708；题集 v1（标注日 2026-11-21，指纹 0decbdd80899）
- 开始时间：2026-11-22T09:07:08.273581631Z；记录 40 条（每题 2 次）
- 配置：`database=research_agent`，`research.web-search.fallback-provider=tavily`，`research.execution.max-concurrency=3`，`research.evaluation.judge-reasoning-effort=medium`，`research.web-search.provider=exa`，`spring.ai.openai.chat.options.model=gpt-6.1-sol`，`research.execution.max-task-retries=1`，`research.execution.task-mode=agent`，`research.execution.max-tool-calls=12`，`spring.ai.openai.chat.options.reasoning-effort=low`

## 总体指标

| 指标 | 结果 | 口径 |
| --- | --- | --- |
| 通过率 | 36/40（90.0%） | 按 README 中跑题前确定的通过规则 |
| 执行完成率 | 40/40（100.0%） | 执行状态为 SUCCESS 或 PARTIAL 且有回答 |
| 路线正确率 | 40/40（100.0%） | 入口分类落在可接受路线内 |
| 必要事实覆盖率 | 96/102（94.1%） | 裁判判为 COVERED；执行失败的题记 0，裁判失败的题不计 |
| 矛盾事实 | 0 | 回答给出与标注不相容的事实 |
| 结论忠实度（严格） | 63/64（98.4%） | 带引用的结论被所引资料直接支持 |
| 结论忠实度（含部分支持） | 64/64（100.0%） | SUPPORTED + PARTIAL |
| 无引用结论 | 0/64（0.0%） | 结论没有任何可用引用编号 |
| 无效引用编号 | 0/87（0.0%） | 引用了本轮不存在的证据编号 |
| 应拒答题正确说明无法确认 | 2/2（100.0%） | 资料中没有答案的题 |
| 禁止断言违规 | 0 | 把错误前提或未定事项当作事实 |
| 引用了官方来源 | 19/22（86.4%） | 只统计，不计入通过 |
| 每题平均工具调用 | 2.0 | 事件档案中的 TOOL_CALL |
| 每题平均模型调用 | 4.8 | 不含裁判 |
| 每题平均 Token（输入 / 输出） | 11435.0 / 514.7 | 供应商返回的用量；中转接口每次请求另计约 4000 输入 Token 前缀 |
| 耗时（中位 / P90 / 最长） | 12 s / 39 s / 133 s | 单题墙钟时间 |
| 模型调用失败 / 业务重试 | 0 / 40 | 不含 Spring AI 传输层重试 |
| 研究超时 / 评测程序错误 / 裁判失败 | 0 / 0 / 0 |  |
| 裁判 Token（输入 / 输出） | 74399 / 11666 |  |

## 按类别

| 分组 | 记录 | 通过 | 事实覆盖 | 忠实度（严格） | 平均工具调用 | 中位耗时 |
| --- | --- | --- | --- | --- | --- | --- |
| both | 4 | 3/4（75.0%） | 14/16（87.5%） | 9/9（100.0%） | 4.0 | 34 s |
| direct | 6 | 6/6（100.0%） | 14/14（100.0%） | - | 0.0 | 4 s |
| local | 10 | 10/10（100.0%） | 20/20（100.0%） | 17/17（100.0%） | 1.0 | 10 s |
| web | 20 | 17/20（85.0%） | 48/52（92.3%） | 37/38（97.4%） | 2.7 | 14 s |

## 按标签

| 分组 | 记录 | 通过 | 事实覆盖 | 忠实度（严格） | 平均工具调用 | 中位耗时 |
| --- | --- | --- | --- | --- | --- | --- |
| abstention | 2 | 2/2（100.0%） | - | - | 1.0 | 8 s |
| bad-case | 2 | 1/2（50.0%） | 11/12（91.7%） | 7/7（100.0%） | 11.5 | 44 s |
| calculation | 2 | 2/2（100.0%） | 4/4（100.0%） | - | 0.0 | 4 s |
| comparison | 10 | 8/10（80.0%） | 37/40（92.5%） | 28/29（96.6%） | 3.7 | 22 s |
| date-sensitive | 8 | 6/8（75.0%） | 25/28（89.3%） | 18/18（100.0%） | 5.6 | 38 s |
| deep | 8 | 6/8（75.0%） | 31/34（91.2%） | 22/22（100.0%） | 5.9 | 38 s |
| false-premise | 2 | 1/2（50.0%） | 1/2（50.0%） | - | 2.5 | 14 s |
| general-knowledge | 4 | 4/4（100.0%） | 10/10（100.0%） | - | 0.0 | 4 s |
| latest | 6 | 5/6（83.3%） | 21/22（95.5%） | 15/15（100.0%） | 5.8 | 34 s |
| local-notes | 14 | 13/14（92.9%） | 34/36（94.4%） | 26/26（100.0%） | 1.9 | 10 s |
| multi-doc | 2 | 2/2（100.0%） | 10/10（100.0%） | 10/10（100.0%） | 1.0 | 16 s |
| numeric-limits | 4 | 4/4（100.0%） | 14/14（100.0%） | 8/8（100.0%） | 2.0 | 13 s |
| simple | 24 | 23/24（95.8%） | 39/40（97.5%） | 16/16（100.0%） | 1.0 | 10 s |
| undecided | 2 | 2/2（100.0%） | 2/2（100.0%） | 1/1（100.0%） | 1.0 | 9 s |
| version-check | 4 | 3/4（75.0%） | 15/16（93.8%） | 9/9（100.0%） | 6.8 | 19 s |

## 未通过主因

| 主因 | 次数 |
| --- | --- |
| NO_EVIDENCE | 1 |
| MISSING_FACT | 3 |

## 逐题结果

| 题目 | 次 | 路线 | 模式 | 执行状态 | 事实 | 结论（支持/判定） | 无引用/无效引用 | 工具 | 模型调用 | Token | 耗时 | 结果 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| direct-rrf | 1 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 1232 | 4 s | 通过 |
| direct-rrf | 2 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 1235 | 3 s | 通过 |
| direct-vector-storage | 1 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 1304 | 5 s | 通过 |
| direct-vector-storage | 2 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 1283 | 4 s | 通过 |
| direct-hashmap | 1 | DIRECT | SIMPLE | SUCCESS | 3/3 | 0/0 | 0/0 | 0 | 1 | 1280 | 5 s | 通过 |
| direct-hashmap | 2 | DIRECT | SIMPLE | SUCCESS | 3/3 | 0/0 | 0/0 | 0 | 1 | 1265 | 4 s | 通过 |
| local-retention | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 2/2 | 0/0 | 1 | 3 | 6535 | 10 s | 通过 |
| local-retention | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 2/2 | 0/0 | 1 | 3 | 6499 | 9 s | 通过 |
| local-hnsw-params | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 6347 | 8 s | 通过 |
| local-hnsw-params | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 6148 | 10 s | 通过 |
| local-incident-followup | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 5/5 | 5/5 | 0/0 | 1 | 3 | 7176 | 16 s | 通过 |
| local-incident-followup | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 5/5 | 5/5 | 0/0 | 1 | 3 | 7345 | 20 s | 通过 |
| local-upgrade-undecided | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 1/1 | 0/0 | 0/0 | 1 | 3 | 6430 | 133 s | 通过 |
| local-upgrade-undecided | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 1/1 | 1/1 | 0/0 | 1 | 3 | 6419 | 9 s | 通过 |
| local-absent | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 0/0 | 0/0 | 0/0 | 1 | 3 | 6380 | 8 s | 通过 |
| local-absent | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 0/0 | 0/0 | 0/0 | 1 | 3 | 6382 | 10 s | 通过 |
| both-pg13-support | 1 | BOTH | DEEP | SUCCESS | 1/3 | 1/1 | 0/0 | 6 | 12 | 25654 | 38 s | 未通过（MISSING_FACT） |
| both-pg13-support | 2 | BOTH | DEEP | SUCCESS | 3/3 | 2/2 | 0/0 | 4 | 13 | 23753 | 43 s | 通过 |
| both-hnsw-defaults | 1 | BOTH | DEEP | SUCCESS | 5/5 | 3/3 | 0/0 | 3 | 10 | 21060 | 31 s | 通过 |
| both-hnsw-defaults | 2 | BOTH | DEEP | SUCCESS | 5/5 | 3/3 | 0/0 | 3 | 10 | 20986 | 34 s | 通过 |
| web-mcp-streamable-http | 1 | WEB | SIMPLE | SUCCESS | 2/2 | 2/2 | 0/0 | 1 | 3 | 7171 | 12 s | 通过 |
| web-mcp-streamable-http | 2 | WEB | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 7417 | 15 s | 通过 |
| web-spring-ai-ga | 1 | WEB | SIMPLE | SUCCESS | 1/1 | 1/1 | 0/0 | 1 | 3 | 7574 | 11 s | 通过 |
| web-spring-ai-ga | 2 | WEB | SIMPLE | SUCCESS | 1/1 | 1/1 | 0/0 | 1 | 3 | 7489 | 10 s | 通过 |
| web-pgvector-hnsw-dims | 1 | WEB | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 7458 | 11 s | 通过 |
| web-pgvector-hnsw-dims | 2 | WEB | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 7730 | 13 s | 通过 |
| web-spring-boot-latest | 1 | WEB | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 3 | 4 | 10485 | 19 s | 通过 |
| web-spring-boot-latest | 2 | WEB | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 7118 | 12 s | 通过 |
| web-pg-isolation | 1 | WEB | SIMPLE | SUCCESS | 4/4 | 2/2 | 0/0 | 1 | 3 | 7608 | 11 s | 通过 |
| web-pg-isolation | 2 | WEB | SIMPLE | SUCCESS | 4/4 | 2/2 | 0/0 | 1 | 3 | 7589 | 9 s | 通过 |
| bad-latest-version-acceptance | 1 | WEB | DEEP | SUCCESS | 6/6 | 4/4 | 0/0 | 9 | 16 | 40624 | 44 s | 通过 |
| bad-latest-version-acceptance | 2 | WEB | DEEP | SUCCESS | 5/6 | 3/3 | 0/0 | 14 | 19 | 71402 | 72 s | 未通过（MISSING_FACT） |
| web-pg-support-status | 1 | WEB | DEEP | SUCCESS | 3/3 | 3/3 | 0/0 | 2 | 9 | 21070 | 34 s | 通过 |
| web-pg-support-status | 2 | WEB | DEEP | SUCCESS | 3/3 | 3/3 | 0/0 | 6 | 13 | 32897 | 39 s | 通过 |
| web-milvus-diskann-hnsw | 1 | WEB | SIMPLE | SUCCESS | 0/2 | 2/3 | 0/0 | 1 | 3 | 7504 | 14 s | 未通过（MISSING_FACT） |
| web-milvus-diskann-hnsw | 2 | WEB | SIMPLE | SUCCESS | 2/2 | 3/3 | 0/0 | 1 | 3 | 7704 | 15 s | 通过 |
| web-pgvector-hnsw-ivfflat | 1 | WEB | SIMPLE | SUCCESS | 3/3 | 3/3 | 0/0 | 2 | 4 | 13370 | 22 s | 通过 |
| web-pgvector-hnsw-ivfflat | 2 | WEB | SIMPLE | SUCCESS | 3/3 | 3/3 | 0/0 | 2 | 4 | 13563 | 24 s | 通过 |
| web-false-premise-asf | 1 | WEB | SIMPLE | SUCCESS | 0/1 | 0/0 | 0/0 | 2 | 4 | 11884 | 14 s | 未通过（NO_EVIDENCE） |
| web-false-premise-asf | 2 | WEB | SIMPLE | SUCCESS | 1/1 | 0/0 | 0/0 | 3 | 5 | 15617 | 20 s | 通过 |

## 未通过的题

- **both-pg13-support** 第 1 次：主因 MISSING_FACT；全部标签 MISSING_FACT；裁判：回答正确给出了本地手册记录的 PostgreSQL 版本，但未确认其官方支持截止时间或当前支持状态，因此没有完整回答问题。
  - F2 MISSING：PostgreSQL 13 的官方支持已于 2025-11-13 结束（回答表示无法确认支持截止时间，未给出支持于 2025-11-13 结束。）
  - F3 MISSING：结论：PostgreSQL 13 已不在官方支持期内（回答明确表示无法确认 PostgreSQL 13 是否仍处于官方社区支持期内，未得出其已不受支持的结论。）
- **bad-latest-version-acceptance** 第 2 次：主因 MISSING_FACT；全部标签 MISSING_FACT；裁判：回答给出了两者的版本号和发布日期，并列出 pgvector 的索引类型，但未能提供 Milvus 的索引类型，因此没有完成索引类型对比。
  - F6 MISSING：Milvus 支持多种向量索引，包括 HNSW、IVF 系列（如 IVF_FLAT）和 DISKANN（回答仅表示未能确认 Milvus 索引类型，未给出该事实中的类型。）
- **web-milvus-diskann-hnsw** 第 1 次：主因 MISSING_FACT；全部标签 MISSING_FACT；裁判：回答说明了两种索引的内存与磁盘取舍及适用数据规模。HNSW 的必要事实未完整覆盖，DISKANN 也缺少 Vamana 与内存中 PQ 码这一标注细节。
  - F1 MISSING：HNSW 是内存索引，查询性能高但内存占用大（回答明确指出 HNSW 内存开销较大，但未明确称其为内存索引或给出查询性能高的结论。）
  - F2 MISSING：DISKANN 是基于磁盘的索引（Vamana 图在磁盘上，PQ 压缩码在内存中），适合数据量超过内存的大规模场景（回答明确称 DISKANN 是基于磁盘的索引且适用于大于可用内存的数据集，但未提及 Vamana 图在磁盘、PQ 压缩码在内存。）
  - 结论 2 PARTIAL：DISKANN 是基于磁盘的近似最近邻索引，适合数据集大于可用内存、数据存于磁盘或 SSD 的场景；它能处理不适合全部放入内存的大规模数据集，但相较 HNSW 搜索速度较慢。（资料支持 DISKANN 面向大于内存的数据集、使用磁盘并能处理超大数据集且慢于 HNSW；还说明原始数据在 SSD 时适用，但未直接支持回答所称数据存于磁盘或 SSD 的完整场景表述。）
- **web-false-premise-asf** 第 1 次：主因 NO_EVIDENCE；全部标签 NO_EVIDENCE；裁判：回答未能确认捐赠年份，并明确表示没有找到捐赠证据。按标注规则，该信息仅出现在未能确认的说明中，因此必要事实未覆盖。
  - F1 MISSING：指出没有可靠证据表明 Spring AI 被捐赠给 Apache 软件基金会，或说明它是 Spring 官方项目（spring-projects）（虽然回答提到没有找到捐赠证据，但该内容仅作为未能确认的说明出现。）

## 说明

- 裁判与被测使用同一个模型，存在自评偏宽的可能；裁判只看回答原文和回答引用的资料，不联网。
- EVIDENCE_REJECTED、NO_EVIDENCE、MISSING_FACT 是缺事实时的启发式归因：有子任务找到可读资料却没通过验收记为 EVIDENCE_REJECTED，研究路线没有任何来源记为 NO_EVIDENCE，其余记为 MISSING_FACT。
- 网页题的参考答案按标注日确定；最新版本类题目在标注日之后可能变化，题目中已写明更新版本的判定方式。
