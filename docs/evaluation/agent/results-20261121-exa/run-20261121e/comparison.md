# 评测对比

| 指标 | new-exa-v3 | old-exa-2 |
| --- | --- | --- |
| 运行编号 | new-exa-v3-20261121-162626 | old-exa-2-20261121-164631 |
| 配置 | research.execution.max-concurrency=3<br>research.evaluation.judge-reasoning-effort=medium<br>research.web-search.provider=exa<br>spring.ai.openai.chat.options.model=gpt-6.1-sol<br>research.execution.max-task-retries=1<br>research.execution.task-mode=agent<br>research.execution.max-tool-calls=12<br>spring.ai.openai.chat.options.reasoning-effort=low<br>database=research_agent<br>research.web-search.fallback-provider=tavily | research.execution.max-concurrency=3<br>research.evaluation.judge-reasoning-effort=medium<br>research.web-search.provider=exa<br>spring.ai.openai.chat.options.model=gpt-6.1-sol<br>research.execution.max-task-retries=1<br>research.execution.task-mode=agent<br>research.execution.max-tool-calls=12<br>spring.ai.openai.chat.options.reasoning-effort=low<br>database=research_agent<br>research.web-search.fallback-provider=tavily |
| 通过率 | 36/40（90.0%） | 30/40（75.0%） |
| 执行完成率 | 40/40（100.0%） | 40/40（100.0%） |
| 路线正确率 | 40/40（100.0%） | 40/40（100.0%） |
| 必要事实覆盖率 | 95/102（93.1%） | 85/102（83.3%） |
| 矛盾事实 | 0 | 0 |
| 结论忠实度（严格） | 64/65（98.5%） | 51/55（92.7%） |
| 无引用结论 | 0/65（0.0%） | 1/56（1.8%） |
| 无效引用编号 | 0/90（0.0%） | 2/68（2.9%） |
| 应拒答题正确 | 2/2（100.0%） | 2/2（100.0%） |
| 每题平均工具调用 | 2.5 | 2.7 |
| 每题平均模型调用 | 5.5 | 5.8 |
| 每题平均 Token | 13474.2 | 14929.2 |
| 耗时中位 / P90 | 14 s / 51 s | 17 s / 64 s |

## 逐题

| 题目 | new-exa-v3 | old-exa-2 |
| --- | --- | --- |
| direct-rrf | 2/2 通过，事实 4/4 | 2/2 通过，事实 4/4 |
| direct-vector-storage | 2/2 通过，事实 4/4 | 2/2 通过，事实 4/4 |
| direct-hashmap | 2/2 通过，事实 6/6 | 2/2 通过，事实 6/6 |
| local-retention | 2/2 通过，事实 4/4 | 2/2 通过，事实 4/4 |
| local-hnsw-params | 2/2 通过，事实 4/4 | 2/2 通过，事实 4/4 |
| local-incident-followup | 2/2 通过，事实 10/10 | 2/2 通过，事实 10/10 |
| local-upgrade-undecided | 2/2 通过，事实 2/2 | 2/2 通过，事实 2/2 |
| local-absent | 2/2 通过，事实 0/0 | 2/2 通过，事实 0/0 |
| both-pg13-support | 2/2 通过，事实 6/6 | 0/2 通过（EVIDENCE_REJECTED），事实 2/6 |
| both-hnsw-defaults | 2/2 通过，事实 10/10 | 2/2 通过，事实 10/10 |
| web-mcp-streamable-http | 2/2 通过，事实 4/4 | 2/2 通过，事实 4/4 |
| web-spring-ai-ga | 2/2 通过，事实 2/2 | 2/2 通过，事实 2/2 |
| web-pgvector-hnsw-dims | 2/2 通过，事实 4/4 | 2/2 通过，事实 4/4 |
| web-spring-boot-latest | 1/2 通过（MISSING_FACT），事实 3/4 | 2/2 通过，事实 4/4 |
| web-pg-isolation | 2/2 通过，事实 8/8 | 2/2 通过，事实 8/8 |
| bad-latest-version-acceptance | 0/2 通过（EVIDENCE_REJECTED），事实 7/12 | 0/2 通过（INVALID_CITATION、UNFAITHFUL_CLAIM），事实 11/12 |
| web-pg-support-status | 1/2 通过（MISSING_FACT），事实 5/6 | 1/2 通过（MISSING_FACT），事实 3/6 |
| web-milvus-diskann-hnsw | 2/2 通过，事实 4/4 | 0/2 通过（NO_EVIDENCE、MISSING_FACT），事实 0/4 |
| web-pgvector-hnsw-ivfflat | 2/2 通过，事实 6/6 | 1/2 通过（NO_EVIDENCE），事实 3/6 |
| web-false-premise-asf | 2/2 通过，事实 2/2 | 0/2 通过（NO_EVIDENCE），事实 0/2 |

## 相对 new-exa-v3 的变化

### old-exa-2

- 由未通过变为通过：web-spring-boot-latest
- 由通过变为未通过：both-pg13-support, web-milvus-diskann-hnsw, web-pgvector-hnsw-ivfflat, web-false-premise-asf

## 坏例

| 题目 | new-exa-v3 | old-exa-2 |
| --- | --- | --- |
| bad-latest-version-acceptance | 0/2 通过（EVIDENCE_REJECTED），事实 7/12 | 0/2 通过（INVALID_CITATION、UNFAITHFUL_CLAIM），事实 11/12 |
