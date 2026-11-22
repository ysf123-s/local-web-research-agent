# 评测对比

| 指标 | new-v4 | v3-exa |
| --- | --- | --- |
| 运行编号 | new-v4-20261122-090708 | v3-exa-20261122-092601 |
| 配置 | spring.ai.openai.chat.options.reasoning-effort=low<br>research.execution.max-tool-calls=12<br>database=research_agent<br>research.web-search.fallback-provider=tavily<br>research.execution.max-concurrency=3<br>research.evaluation.judge-reasoning-effort=medium<br>research.web-search.provider=exa<br>spring.ai.openai.chat.options.model=gpt-6.1-sol<br>research.execution.max-task-retries=1<br>research.execution.task-mode=agent | spring.ai.openai.chat.options.reasoning-effort=low<br>research.execution.max-tool-calls=12<br>database=research_agent<br>research.web-search.fallback-provider=tavily<br>research.execution.max-concurrency=3<br>research.evaluation.judge-reasoning-effort=medium<br>research.web-search.provider=exa<br>spring.ai.openai.chat.options.model=gpt-6.1-sol<br>research.execution.max-task-retries=1<br>research.execution.task-mode=agent |
| 通过率 | 36/40（90.0%） | 34/40（85.0%） |
| 执行完成率 | 40/40（100.0%） | 40/40（100.0%） |
| 路线正确率 | 40/40（100.0%） | 40/40（100.0%） |
| 必要事实覆盖率 | 96/102（94.1%） | 89/102（87.3%） |
| 矛盾事实 | 0 | 0 |
| 结论忠实度（严格） | 63/64（98.4%） | 60/63（95.2%） |
| 无引用结论 | 0/64（0.0%） | 0/63（0.0%） |
| 无效引用编号 | 0/87（0.0%） | 0/83（0.0%） |
| 应拒答题正确 | 2/2（100.0%） | 2/2（100.0%） |
| 每题平均工具调用 | 2.0 | 2.2 |
| 每题平均模型调用 | 4.8 | 5.1 |
| 每题平均 Token | 11949.7 | 13863.8 |
| 耗时中位 / P90 | 12 s / 39 s | 16 s / 42 s |

## 逐题

| 题目 | new-v4 | v3-exa |
| --- | --- | --- |
| direct-rrf | 2/2 通过，事实 4/4 | 2/2 通过，事实 4/4 |
| direct-vector-storage | 2/2 通过，事实 4/4 | 2/2 通过，事实 4/4 |
| direct-hashmap | 2/2 通过，事实 6/6 | 2/2 通过，事实 6/6 |
| local-retention | 2/2 通过，事实 4/4 | 2/2 通过，事实 4/4 |
| local-hnsw-params | 2/2 通过，事实 4/4 | 2/2 通过，事实 4/4 |
| local-incident-followup | 2/2 通过，事实 10/10 | 2/2 通过，事实 10/10 |
| local-upgrade-undecided | 2/2 通过，事实 2/2 | 2/2 通过，事实 2/2 |
| local-absent | 2/2 通过，事实 0/0 | 2/2 通过，事实 0/0 |
| both-pg13-support | 1/2 通过（MISSING_FACT），事实 4/6 | 1/2 通过（UNFAITHFUL_CLAIM），事实 5/6 |
| both-hnsw-defaults | 2/2 通过，事实 10/10 | 2/2 通过，事实 10/10 |
| web-mcp-streamable-http | 2/2 通过，事实 4/4 | 2/2 通过，事实 4/4 |
| web-spring-ai-ga | 2/2 通过，事实 2/2 | 2/2 通过，事实 2/2 |
| web-pgvector-hnsw-dims | 2/2 通过，事实 4/4 | 2/2 通过，事实 4/4 |
| web-spring-boot-latest | 2/2 通过，事实 4/4 | 2/2 通过，事实 4/4 |
| web-pg-isolation | 2/2 通过，事实 8/8 | 2/2 通过，事实 8/8 |
| bad-latest-version-acceptance | 1/2 通过（MISSING_FACT），事实 11/12 | 0/2 通过（MISSING_FACT、EVIDENCE_REJECTED），事实 5/12 |
| web-pg-support-status | 2/2 通过，事实 6/6 | 2/2 通过，事实 6/6 |
| web-milvus-diskann-hnsw | 1/2 通过（MISSING_FACT），事实 2/4 | 0/2 通过（NO_EVIDENCE），事实 0/4 |
| web-pgvector-hnsw-ivfflat | 2/2 通过，事实 6/6 | 2/2 通过，事实 6/6 |
| web-false-premise-asf | 1/2 通过（NO_EVIDENCE），事实 1/2 | 1/2 通过（NO_EVIDENCE），事实 1/2 |

## 相对 new-v4 的变化

### v3-exa

- 由未通过变为通过：无
- 由通过变为未通过：无

## 坏例

| 题目 | new-v4 | v3-exa |
| --- | --- | --- |
| bad-latest-version-acceptance | 1/2 通过（MISSING_FACT），事实 11/12 | 0/2 通过（MISSING_FACT、EVIDENCE_REJECTED），事实 5/12 |
