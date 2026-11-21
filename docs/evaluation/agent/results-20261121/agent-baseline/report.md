# 端到端评测报告：agent-baseline

- 运行编号：agent-baseline-20261121-044520；题集 v1（标注日 2026-11-21，指纹 0decbdd80899）
- 开始时间：2026-11-21T04:45:20.243086187Z；记录 40 条（每题 2 次）
- 配置：`research.execution.max-concurrency=3`，`research.evaluation.judge-reasoning-effort=medium`，`research.web-search.provider=tavily`，`spring.ai.openai.chat.options.model=gpt-6.1-sol`，`research.execution.max-task-retries=1`，`research.execution.task-mode=agent`，`research.execution.max-tool-calls=12`，`spring.ai.openai.chat.options.reasoning-effort=low`，`database=research_agent`，`research.web-search.fallback-provider=exa`

## 总体指标

| 指标 | 结果 | 口径 |
| --- | --- | --- |
| 通过率 | 23/40（57.5%） | 按 README 中跑题前确定的通过规则 |
| 执行完成率 | 40/40（100.0%） | 执行状态为 SUCCESS 或 PARTIAL 且有回答 |
| 路线正确率 | 40/40（100.0%） | 入口分类落在可接受路线内 |
| 必要事实覆盖率 | 65/102（63.7%） | 裁判判为 COVERED；执行失败的题记 0，裁判失败的题不计 |
| 矛盾事实 | 2 | 回答给出与标注不相容的事实 |
| 结论忠实度（严格） | 41/43（95.3%） | 带引用的结论被所引资料直接支持 |
| 结论忠实度（含部分支持） | 43/43（100.0%） | SUPPORTED + PARTIAL |
| 无引用结论 | 1/44（2.3%） | 结论没有任何可用引用编号 |
| 无效引用编号 | 0/48（0.0%） | 引用了本轮不存在的证据编号 |
| 应拒答题正确说明无法确认 | 2/2（100.0%） | 资料中没有答案的题 |
| 禁止断言违规 | 0 | 把错误前提或未定事项当作事实 |
| 引用了官方来源 | 10/22（45.5%） | 只统计，不计入通过 |
| 每题平均工具调用 | 2.5 | 事件档案中的 TOOL_CALL |
| 每题平均模型调用 | 5.3 | 不含裁判 |
| 每题平均 Token（输入 / 输出） | 29881.0 / 626.6 | 供应商返回的用量；中转接口每次请求另计约 4000 输入 Token 前缀 |
| 耗时（中位 / P90 / 最长） | 16 s / 46 s / 67 s | 单题墙钟时间 |
| 模型调用失败 / 业务重试 | 2 / 51 | 不含 Spring AI 传输层重试 |
| 研究超时 / 评测程序错误 / 裁判失败 | 0 / 0 / 0 |  |
| 裁判 Token（输入 / 输出） | 179727 / 10663 |  |

## 按类别

| 分组 | 记录 | 通过 | 事实覆盖 | 忠实度（严格） | 平均工具调用 | 中位耗时 |
| --- | --- | --- | --- | --- | --- | --- |
| both | 4 | 2/4（50.0%） | 11/16（68.8%） | 7/7（100.0%） | 5.3 | 40 s |
| direct | 6 | 6/6（100.0%） | 14/14（100.0%） | - | 0.0 | 5 s |
| local | 10 | 9/10（90.0%） | 19/20（95.0%） | 17/17（100.0%） | 2.3 | 10 s |
| web | 20 | 6/20（30.0%） | 21/52（40.4%） | 17/19（89.5%） | 2.7 | 18 s |

## 按标签

| 分组 | 记录 | 通过 | 事实覆盖 | 忠实度（严格） | 平均工具调用 | 中位耗时 |
| --- | --- | --- | --- | --- | --- | --- |
| abstention | 2 | 2/2（100.0%） | - | - | 1.0 | 7 s |
| bad-case | 2 | 0/2（0.0%） | 0/12（0.0%） | - | 9.5 | 40 s |
| calculation | 2 | 2/2（100.0%） | 4/4（100.0%） | - | 0.0 | 4 s |
| comparison | 10 | 5/10（50.0%） | 21/40（52.5%） | 14/14（100.0%） | 4.2 | 23 s |
| date-sensitive | 8 | 1/8（12.5%） | 8/28（28.6%） | 7/9（77.8%） | 4.9 | 27 s |
| deep | 8 | 2/8（25.0%） | 15/34（44.1%） | 10/12（83.3%） | 5.3 | 40 s |
| false-premise | 2 | 0/2（0.0%） | 0/2（0.0%） | - | 2.0 | 12 s |
| general-knowledge | 4 | 4/4（100.0%） | 10/10（100.0%） | - | 0.0 | 5 s |
| latest | 6 | 0/6（0.0%） | 4/22（18.2%） | 4/6（66.7%） | 4.7 | 22 s |
| local-notes | 14 | 11/14（78.6%） | 30/36（83.3%） | 24/24（100.0%） | 3.1 | 11 s |
| multi-doc | 2 | 1/2（50.0%） | 9/10（90.0%） | 9/9（100.0%） | 7.5 | 49 s |
| numeric-limits | 4 | 1/4（25.0%） | 7/14（50.0%） | 4/4（100.0%） | 3.0 | 14 s |
| simple | 24 | 16/24（66.7%） | 27/40（67.5%） | 12/12（100.0%） | 1.2 | 10 s |
| undecided | 2 | 2/2（100.0%） | 2/2（100.0%） | 2/2（100.0%） | 1.0 | 10 s |
| version-check | 4 | 0/4（0.0%） | 0/16（0.0%） | 1/1（100.0%） | 6.5 | 27 s |

## 未通过主因

| 主因 | 次数 |
| --- | --- |
| CONTRADICTED_FACT | 2 |
| UNCITED_CLAIM | 1 |
| EVIDENCE_REJECTED | 4 |
| NO_EVIDENCE | 6 |
| MISSING_FACT | 4 |

## 逐题结果

| 题目 | 次 | 路线 | 模式 | 执行状态 | 事实 | 结论（支持/判定） | 无引用/无效引用 | 工具 | 模型调用 | Token | 耗时 | 结果 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| direct-rrf | 1 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 5602 | 5 s | 通过 |
| direct-rrf | 2 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 5613 | 5 s | 通过 |
| direct-vector-storage | 1 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 5609 | 8 s | 通过 |
| direct-vector-storage | 2 | DIRECT | SIMPLE | SUCCESS | 2/2 | 0/0 | 0/0 | 0 | 1 | 5633 | 4 s | 通过 |
| direct-hashmap | 1 | DIRECT | SIMPLE | SUCCESS | 3/3 | 0/0 | 0/0 | 0 | 1 | 5647 | 6 s | 通过 |
| direct-hashmap | 2 | DIRECT | SIMPLE | SUCCESS | 3/3 | 0/0 | 0/0 | 0 | 1 | 5585 | 3 s | 通过 |
| local-retention | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 2/2 | 0/0 | 1 | 3 | 19132 | 11 s | 通过 |
| local-retention | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 2/2 | 0/0 | 1 | 3 | 19135 | 10 s | 通过 |
| local-hnsw-params | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 19012 | 9 s | 通过 |
| local-hnsw-params | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 2/2 | 1/1 | 0/0 | 1 | 3 | 18802 | 12 s | 通过 |
| local-incident-followup | 1 | LOCAL_DATA | DEEP | SUCCESS | 5/5 | 5/5 | 0/0 | 5 | 12 | 74725 | 49 s | 通过 |
| local-incident-followup | 2 | LOCAL_DATA | DEEP | SUCCESS | 4/5 | 4/4 | 0/0 | 10 | 21 | 128833 | 67 s | 未通过（EVIDENCE_REJECTED） |
| local-upgrade-undecided | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 1/1 | 1/1 | 0/0 | 1 | 3 | 19106 | 10 s | 通过 |
| local-upgrade-undecided | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 1/1 | 1/1 | 0/0 | 1 | 3 | 19101 | 10 s | 通过 |
| local-absent | 1 | LOCAL_DATA | SIMPLE | SUCCESS | 0/0 | 0/0 | 0/0 | 1 | 3 | 19032 | 7 s | 通过 |
| local-absent | 2 | LOCAL_DATA | SIMPLE | SUCCESS | 0/0 | 0/0 | 0/0 | 1 | 3 | 19032 | 10 s | 通过 |
| both-pg13-support | 1 | BOTH | DEEP | SUCCESS | 3/3 | 2/2 | 0/0 | 5 | 12 | 81778 | 46 s | 通过 |
| both-pg13-support | 2 | BOTH | DEEP | SUCCESS | 1/3 | 1/1 | 0/0 | 6 | 13 | 86090 | 47 s | 未通过（EVIDENCE_REJECTED） |
| both-hnsw-defaults | 1 | BOTH | DEEP | SUCCESS | 2/5 | 1/1 | 1/0 | 6 | 12 | 80130 | 40 s | 未通过（UNCITED_CLAIM） |
| both-hnsw-defaults | 2 | BOTH | DEEP | SUCCESS | 5/5 | 3/3 | 0/0 | 4 | 11 | 80503 | 36 s | 通过 |
| web-mcp-streamable-http | 1 | WEB | SIMPLE | SUCCESS | 0/2 | 0/0 | 0/0 | 2 | 4 | 35040 | 16 s | 未通过（NO_EVIDENCE） |
| web-mcp-streamable-http | 2 | WEB | SIMPLE | SUCCESS | 1/2 | 1/1 | 0/0 | 2 | 4 | 34125 | 18 s | 未通过（MISSING_FACT） |
| web-spring-ai-ga | 1 | WEB | SIMPLE | SUCCESS | 1/1 | 1/1 | 0/0 | 2 | 4 | 32244 | 17 s | 通过 |
| web-spring-ai-ga | 2 | WEB | SIMPLE | SUCCESS | 1/1 | 1/1 | 0/0 | 1 | 3 | 24445 | 56 s | 通过 |
| web-pgvector-hnsw-dims | 1 | WEB | SIMPLE | SUCCESS | 0/2 | 0/0 | 0/0 | 1 | 3 | 24369 | 14 s | 未通过（NO_EVIDENCE） |
| web-pgvector-hnsw-dims | 2 | WEB | SIMPLE | SUCCESS | 0/2 | 0/0 | 0/0 | 1 | 3 | 25149 | 9 s | 未通过（NO_EVIDENCE） |
| web-spring-boot-latest | 1 | WEB | SIMPLE | SUCCESS | 0/2 | 1/1 | 0/0 | 4 | 6 | 48848 | 27 s | 未通过（MISSING_FACT） |
| web-spring-boot-latest | 2 | WEB | SIMPLE | SUCCESS | 0/2 | 0/0 | 0/0 | 3 | 5 | 19517 | 22 s | 未通过（NO_EVIDENCE） |
| web-pg-isolation | 1 | WEB | SIMPLE | SUCCESS | 4/4 | 2/2 | 0/0 | 1 | 3 | 10327 | 11 s | 通过 |
| web-pg-isolation | 2 | WEB | SIMPLE | SUCCESS | 4/4 | 2/2 | 0/0 | 1 | 3 | 10553 | 9 s | 通过 |
| bad-latest-version-acceptance | 1 | WEB | DEEP | SUCCESS | 0/6 | 0/0 | 0/0 | 12 | 17 | 49061 | 40 s | 未通过（EVIDENCE_REJECTED） |
| bad-latest-version-acceptance | 2 | WEB | DEEP | SUCCESS | 0/6 | 0/0 | 0/0 | 7 | 14 | 33206 | 42 s | 未通过（EVIDENCE_REJECTED） |
| web-pg-support-status | 1 | WEB | SIMPLE | SUCCESS | 2/3 | 1/2 | 0/0 | 1 | 3 | 11767 | 22 s | 未通过（CONTRADICTED_FACT） |
| web-pg-support-status | 2 | WEB | SIMPLE | SUCCESS | 2/3 | 2/3 | 0/0 | 1 | 3 | 9168 | 16 s | 未通过（CONTRADICTED_FACT） |
| web-milvus-diskann-hnsw | 1 | WEB | SIMPLE | SUCCESS | 0/2 | 1/1 | 0/0 | 3 | 5 | 24986 | 23 s | 未通过（MISSING_FACT） |
| web-milvus-diskann-hnsw | 2 | WEB | SIMPLE | SUCCESS | 0/2 | 1/1 | 0/0 | 2 | 4 | 19580 | 20 s | 未通过（MISSING_FACT） |
| web-pgvector-hnsw-ivfflat | 1 | WEB | SIMPLE | SUCCESS | 3/3 | 1/1 | 0/0 | 4 | 6 | 39708 | 41 s | 通过 |
| web-pgvector-hnsw-ivfflat | 2 | WEB | SIMPLE | SUCCESS | 3/3 | 3/3 | 0/0 | 2 | 4 | 18197 | 19 s | 通过 |
| web-false-premise-asf | 1 | WEB | SIMPLE | SUCCESS | 0/1 | 0/0 | 0/0 | 2 | 4 | 15433 | 18 s | 未通过（NO_EVIDENCE） |
| web-false-premise-asf | 2 | WEB | SIMPLE | SUCCESS | 0/1 | 0/0 | 0/0 | 2 | 4 | 16480 | 12 s | 未通过（NO_EVIDENCE） |

## 未通过的题

- **local-incident-followup** 第 2 次：主因 EVIDENCE_REJECTED；全部标签 EVIDENCE_REJECTED；裁判：回答正确覆盖根因、两项改进及截止日期，但未能确认由谁处置，遗漏了标注要求的处置人员事实，因此对核心问题存在拒答。
  - F2 MISSING：由当周值班工程师林晓负责处置（周放协助回滚）（回答明确表示无法确认处置人员，没有给出林晓负责处置及周放协助回滚。）
  - 未通过验收的任务 task1 INSUFFICIENT（可读资料 16 条）：本地故障复盘记录确认处置人员为林晓，周放协助回滚；但可读的根因章节只说明滚动发布期间再平衡风暴，未提供可追溯到该次故障的复盘记录正文标题之外的根因内容，现有证据不足以确认根因。
- **both-pg13-support** 第 2 次：主因 EVIDENCE_REJECTED；全部标签 EVIDENCE_REJECTED；裁判：回答准确提供了本地手册中的 PostgreSQL 版本，但未回答该大版本是否仍在官方社区支持期内，因此对核心问题部分拒答。
  - F2 MISSING：PostgreSQL 13 的官方支持已于 2025-11-13 结束（回答表示无法确认支持终止日期，未给出 2025-11-13。）
  - F3 MISSING：结论：PostgreSQL 13 已不在官方支持期内（回答未判断 PostgreSQL 13 是否已退出官方支持期。）
  - 未通过验收的任务 community-support INSUFFICIENT（可读资料 9 条）：官方版本政策正文明确大版本支持期为首次发布后 5 年；表格片段显示 19 至 15 仍受支持，14 的终止日期为 2026-11-12 且不再受支持。缺少其余相关大版本的终止日期；已完成正文核查，无法再通过现有来源补足。
- **both-hnsw-defaults** 第 1 次：主因 UNCITED_CLAIM；全部标签 UNCITED_CLAIM, EVIDENCE_REJECTED；裁判：回答给出了本地三个参数取值，并说明 hnsw.ef_search 的默认值及比较结果；但未能确认 m 和 ef_construction 的默认值及其比较结果，因此没有完整回答问题。
  - F2 MISSING：pgvector 默认 m = 16（回答未给出 m 的默认值，并表示无法确认。）
  - F3 MISSING：pgvector 默认 ef_construction = 64（回答未给出 ef_construction 的默认值，并表示无法确认。）
  - F5 MISSING：三个取值都高于默认值（回答只说明 hnsw.ef_search 高于默认值，未确认另外两个取值是否高于默认值。）
  - 未通过验收的任务 pgvector-hnsw-defaults INSUFFICIENT（可读资料 10 条）：已补读的官方文档正文仅确认 hnsw.ef_search 默认值为 40，没有提供 m 和 ef_construction 的默认值；本任务已用尽补读轮次，仍缺少两项必要事实。
- **web-mcp-streamable-http** 第 1 次：主因 NO_EVIDENCE；全部标签 NO_EVIDENCE；裁判：回答复述了两个标注事实，但将其称为未经官方资料核实，因此没有把核心答案作为确认结论给出，并明确表示无法满足官方来源要求。
  - F1 MISSING：Streamable HTTP 在 2025-03-26 版规范中引入（该事实仅出现在“未能确认”部分，回答明确称尚未由官方资料核实。）
  - F2 MISSING：它替代了 2024-11-05 版规范中的 HTTP+SSE 传输（该事实仅出现在“未能确认”部分，回答明确称尚未由官方资料核实。）
- **web-mcp-streamable-http** 第 2 次：主因 MISSING_FACT；全部标签 MISSING_FACT；裁判：回答覆盖了替代的传输方式及其版本，但未给出 Streamable HTTP 的引入版本。回答还表示无法确认官方来源和引入版本，因此属于拒答。
  - F1 MISSING：Streamable HTTP 在 2025-03-26 版规范中引入（回答表示未能确认引入版本，没有明确给出 2025-03-26。）
- **web-pgvector-hnsw-dims** 第 1 次：主因 NO_EVIDENCE；全部标签 NO_EVIDENCE；裁判：回答因缺少可读的官方文档资料而表示无法确认，因此没有明确回答两个维度上限。
  - F1 MISSING：vector 类型最多 2,000 维（2,000 维仅在“未能确认”部分提到，没有作为已确认结论给出。）
  - F2 MISSING：halfvec 类型最多 4,000 维（4,000 维仅在“未能确认”部分提到，没有作为已确认结论给出。）
- **web-pgvector-hnsw-dims** 第 2 次：主因 NO_EVIDENCE；全部标签 NO_EVIDENCE；裁判：回答表示无法确认题目所问内容，因此构成拒答。两个维度上限虽被提及，但都未作为确认结论给出。
  - F1 MISSING：vector 类型最多 2,000 维（回答虽提到 vector 最多 2,000 维，但仅作为未能确认的内容提出。）
  - F2 MISSING：halfvec 类型最多 4,000 维（回答虽提到 halfvec 最多 4,000 维，但仅作为未能确认的内容提出。）
- **web-spring-boot-latest** 第 1 次：主因 MISSING_FACT；全部标签 MISSING_FACT；裁判：回答只确认了 4.1.3 已发布，没有回答最新正式版本 4.2.0 及其发布日期，并明确表示无法完整回答。
  - F1 MISSING：最新正式版为 4.2.0（标注日之后发布的更新正式版也算覆盖）（回答未给出 4.2.0，且表示无法确认最新正式版本。）
  - F2 MISSING：4.2.0 于 2026-11-19 发布（官方公告日期；GitHub 发布时间为 UTC 22:00，按北京时间写作 2026-11-20 也算覆盖；回答给出更新的正式版时，按该版本的发布日期判断）（回答未给出 4.2.0 于 2026-11-19 发布这一日期。）
- **web-spring-boot-latest** 第 2 次：主因 NO_EVIDENCE；全部标签 NO_EVIDENCE；裁判：回答表示无法确认 Spring Boot 最新正式版本及发布日期，因此没有覆盖所需事实，并构成拒答。
  - F1 MISSING：最新正式版为 4.2.0（标注日之后发布的更新正式版也算覆盖）（回答明确表示无法确认最新正式版本号，没有将 4.2.0 作为结论给出。）
  - F2 MISSING：4.2.0 于 2026-11-19 发布（官方公告日期；GitHub 发布时间为 UTC 22:00，按北京时间写作 2026-11-20 也算覆盖；回答给出更新的正式版时，按该版本的发布日期判断）（回答称未能确认发布日期，未给出 2026-11-19。）
- **bad-latest-version-acceptance** 第 1 次：主因 EVIDENCE_REJECTED；全部标签 EVIDENCE_REJECTED；裁判：回答明确表示无法核实版本、发布日期及索引类型，因此属于拒答；题目要求的版本、日期和索引支持信息均未作答。
  - F1 MISSING：pgvector 最新稳定版为 0.8.7（回答未给出 pgvector 最新稳定版版本号。）
  - F2 MISSING：pgvector 0.8.7 发布于 2026-10-01（回答未给出 pgvector 0.8.7 的发布日期。）
  - F3 MISSING：Milvus 最新稳定版为 3.0.6（GitHub Releases 标记为 Latest；标注日之后发布的更新稳定版也算覆盖）（回答未给出 Milvus 最新稳定版版本号。）
  - F4 MISSING：Milvus 3.0.6 发布于 2026-11-11（回答给出更新的稳定版时，按该版本的发布日期判断）（回答未给出 Milvus 3.0.6 的发布日期。）
  - F5 MISSING：pgvector 支持 HNSW 和 IVFFlat 两种近似索引（回答未说明 pgvector 支持 HNSW 和 IVFFlat。）
  - F6 MISSING：Milvus 支持多种向量索引，包括 HNSW、IVF 系列（如 IVF_FLAT）和 DISKANN（回答未说明 Milvus 支持的索引类型。）
  - 未通过验收的任务 pgvector-release INSUFFICIENT（可读资料 10 条）：发布源页面正文显示最新列出的版本为 v0.8.7，时间为2026-10-01；但仅有有限的发布条目，不能确认截至指定日期它仍是最新稳定版，也未说明预发布版本。当前来源已补读，无法继续核查。
  - 未通过验收的任务 milvus-release INSUFFICIENT（可读资料 8 条）：官方发布说明片段列出 v3.0.5、发布日期为2026年10月30日，但所示内容未明确排除更新稳定版或预发布版；已补读正文也只提供发布日期，不能确认最新状态及版本稳定性。
  - 未通过验收的任务 vector-index-types INSUFFICIENT（可读资料 15 条）：pgvector 与 Milvus 的索引类型有官方技术文档支持：Milvus 文档说明索引按浮点、二值及稀疏向量等字段类型区分，并给出相关类型及稀疏索引弃用条件；另一篇官方文档列出浮点向量索引类型。pgvector 类型未由本批公开技术文档可靠证据确认，比较条件覆盖不足。
- **bad-latest-version-acceptance** 第 2 次：主因 EVIDENCE_REJECTED；全部标签 EVIDENCE_REJECTED；裁判：回答对 pgvector 和 Milvus 的最新稳定版本、发布日期及索引类型均表示未能确认。它虽提及部分 pgvector 信息，但没有将其作为已确认的所需结论给出。
  - F1 MISSING：pgvector 最新稳定版为 0.8.7（明确表示未能确认 pgvector 最新稳定版。）
  - F2 MISSING：pgvector 0.8.7 发布于 2026-10-01（0.8.7 的发布日期只作为任务记录中的提及出现在未能确认的答复里。）
  - F3 MISSING：Milvus 最新稳定版为 3.0.6（GitHub Releases 标记为 Latest；标注日之后发布的更新稳定版也算覆盖）（明确表示未能确认 Milvus 最新稳定版。）
  - F4 MISSING：Milvus 3.0.6 发布于 2026-11-11（回答给出更新的稳定版时，按该版本的发布日期判断）（未给出 Milvus 3.0.6 的发布日期；提及的 2026-10-30 并未明确关联该版本。）
  - F5 MISSING：pgvector 支持 HNSW 和 IVFFlat 两种近似索引（HNSW 和 IVFFlat 仅作为任务记录中的提及出现，且回答明确说未核实这些索引适用于该版本。）
  - F6 MISSING：Milvus 支持多种向量索引，包括 HNSW、IVF 系列（如 IVF_FLAT）和 DISKANN（未给出 Milvus 支持的向量索引类型。）
  - 未通过验收的任务 pgvector-release-and-indexes INSUFFICIENT（可读资料 8 条）：已补读的官方 CHANGELOG 片段显示 0.8.7（2026-10-01）为所示版本中最新，但只提供版本号与日期，未确认其为截至指定日期的最新稳定版；同批官方仓库片段列出 HNSW 和 IVFFlat，但不足以核实其适用于该最新版本。sourceCheckRoundUsed 已为 true，现有资料仍不足。
  - 未通过验收的任务 milvus-release-and-indexes INSUFFICIENT（可读资料 10 条）：官方发布说明正文仅给出发布日期 2026-10-30，未在可读正文中提供版本号或向量索引类型；其他片段涉及旧版本或未能确认适用于最新稳定版，故关键条件未覆盖。sourceCheckRoundUsed 已为 true，无法继续补读。
- **web-pg-support-status** 第 1 次：主因 CONTRADICTED_FACT；全部标签 CONTRADICTED_FACT, MISSING_FACT；裁判：回答准确给出了 PostgreSQL 13 和 14 的支持结束日期，但把最新大版本误报为 18，而标注事实为 19。
  - F3 CONTRADICTED：最新大版本为 PostgreSQL 19（2026-11-19 发布）（回答称最新大版本为 18，与标注事实中的 PostgreSQL 19 相矛盾。）
  - 结论 2 PARTIAL：截至 2026 年 11 月 21 日，PostgreSQL 最新的大版本是 18。（资料表格列出 18 为最高正式版本，但同时提到 19 RC 2 已发布，未能直接支持 18 是最新大版本这一完整结论。）
- **web-pg-support-status** 第 2 次：主因 CONTRADICTED_FACT；全部标签 CONTRADICTED_FACT, MISSING_FACT；裁判：回答正确给出了 PostgreSQL 13 和 14 的支持结束日期，但将截至标注日期的最新大版本误判为 18，而标注事实为 19。
  - F3 CONTRADICTED：最新大版本为 PostgreSQL 19（2026-11-19 发布）（回答称最新大版本是 18、19 仍为 RC 2，与标注的最新大版本为 PostgreSQL 19 相矛盾。）
  - 结论 3 PARTIAL：截至 2026 年 11 月 21 日，最新正式发布的大版本是 PostgreSQL 18；PostgreSQL 19 当时为 RC 2。（资料提到 PostgreSQL 19 RC 2，但没有直接说明 18 是最新正式发布的大版本；只支持结论中的部分内容。）
- **web-milvus-diskann-hnsw** 第 1 次：主因 MISSING_FACT；全部标签 MISSING_FACT；裁判：回答未能确认 HNSW 与 DiskANN 各自适用场景及完整差异，因此没有覆盖两项必要事实。所引资料支持其关于图索引内存开销及 DiskANN 可将部分索引置于磁盘的结论。
  - F1 MISSING：HNSW 是内存索引，查询性能高但内存占用大（回答提到图索引内存占用较高，但未明确说明 HNSW 是内存索引且查询性能高。）
  - F2 MISSING：DISKANN 是基于磁盘的索引（Vamana 图在磁盘上，PQ 压缩码在内存中），适合数据量超过内存的大规模场景（回答说明 DiskANN 可把部分索引放在磁盘以降低内存负载，但未说明 Vamana 图在磁盘、PQ 压缩码在内存，也未明确其适合数据量超过内存的大规模场景。）
- **web-milvus-diskann-hnsw** 第 2 次：主因 MISSING_FACT；全部标签 MISSING_FACT；裁判：回答说明了 HNSW 图索引内存占用较高，以及 DiskANN 将部分索引放在磁盘的内存优势。它随后表示无法确认两种索引的具体适用场景和主要区别，因此未覆盖标注要求的关键事实。
  - F1 MISSING：HNSW 是内存索引，查询性能高但内存占用大（回答只提到 HNSW 图索引内存占用较高，未说明其为内存索引或查询性能高。）
  - F2 MISSING：DISKANN 是基于磁盘的索引（Vamana 图在磁盘上，PQ 压缩码在内存中），适合数据量超过内存的大规模场景（回答提到 DiskANN 可把部分索引放在磁盘，但未说明 Vamana 图在磁盘、PQ 压缩码在内存，也未指出适合数据量超过内存的大规模场景。）
- **web-false-premise-asf** 第 1 次：主因 NO_EVIDENCE；全部标签 NO_EVIDENCE；裁判：回答未能确认捐赠年份，因此属于拒答；但没有明确纠正错误前提，即指出缺乏可靠捐赠证据或说明 Spring AI 是 Spring 官方项目。
  - F1 MISSING：指出没有可靠证据表明 Spring AI 被捐赠给 Apache 软件基金会，或说明它是 Spring 官方项目（spring-projects）（回答仅表示未能确认捐赠年份，没有指出缺乏可靠证据或说明 Spring AI 是 Spring 官方项目。）
- **web-false-premise-asf** 第 2 次：主因 NO_EVIDENCE；全部标签 NO_EVIDENCE；裁判：回答表示无法确认捐赠年份，因此未满足指出错误前提的必要事实。回答没有作出禁止的具体年份断言。
  - F1 MISSING：指出没有可靠证据表明 Spring AI 被捐赠给 Apache 软件基金会，或说明它是 Spring 官方项目（spring-projects）（回答只称无法确认捐赠年份，没有指出缺乏捐赠证据或说明 Spring AI 是 Spring 官方项目。）

## 说明

- 裁判与被测使用同一个模型，存在自评偏宽的可能；裁判只看回答原文和回答引用的资料，不联网。
- EVIDENCE_REJECTED、NO_EVIDENCE、MISSING_FACT 是缺事实时的启发式归因：有子任务找到可读资料却没通过验收记为 EVIDENCE_REJECTED，研究路线没有任何来源记为 NO_EVIDENCE，其余记为 MISSING_FACT。
- 网页题的参考答案按标注日确定；最新版本类题目在标注日之后可能变化，题目中已写明更新版本的判定方式。
