# 评测对比

| 指标 | old-tavily | old-exa | new-exa |
| --- | --- | --- | --- |
| 运行编号 | old-tavily-20261121-145220 | old-exa-20261121-151129 | new-exa-20261121-152940 |
| 配置 | research.web-search.fallback-provider=exa<br>database=research_agent<br>spring.ai.openai.chat.options.reasoning-effort=low<br>research.execution.max-tool-calls=12<br>research.execution.task-mode=agent<br>research.execution.max-task-retries=1<br>spring.ai.openai.chat.options.model=gpt-6.1-sol<br>research.web-search.provider=tavily<br>research.evaluation.judge-reasoning-effort=medium<br>research.execution.max-concurrency=3 | research.web-search.fallback-provider=tavily<br>database=research_agent<br>research.execution.max-tool-calls=12<br>spring.ai.openai.chat.options.reasoning-effort=low<br>research.execution.task-mode=agent<br>research.execution.max-task-retries=1<br>spring.ai.openai.chat.options.model=gpt-6.1-sol<br>research.web-search.provider=exa<br>research.evaluation.judge-reasoning-effort=medium<br>research.execution.max-concurrency=3 | research.web-search.fallback-provider=tavily<br>database=research_agent<br>spring.ai.openai.chat.options.reasoning-effort=low<br>research.execution.max-tool-calls=12<br>research.execution.task-mode=agent<br>research.execution.max-task-retries=1<br>spring.ai.openai.chat.options.model=gpt-6.1-sol<br>research.web-search.provider=exa<br>research.evaluation.judge-reasoning-effort=medium<br>research.execution.max-concurrency=3 |
| 通过率 | 27/40（67.5%） | 34/40（85.0%） | 35/40（87.5%） |
| 执行完成率 | 40/40（100.0%） | 39/40（97.5%） | 40/40（100.0%） |
| 路线正确率 | 40/40（100.0%） | 39/40（97.5%） | 40/40（100.0%） |
| 必要事实覆盖率 | 74/98（75.5%） | 87/102（85.3%） | 90/102（88.2%） |
| 矛盾事实 | 1 | 0 | 0 |
| 结论忠实度（严格） | 45/53（84.9%） | 60/63（95.2%） | 54/59（91.5%） |
| 无引用结论 | 3/56（5.4%） | 0/63（0.0%） | 0/59（0.0%） |
| 无效引用编号 | 2/66（3.0%） | 0/79（0.0%） | 0/80（0.0%） |
| 应拒答题正确 | 2/2（100.0%） | 2/2（100.0%） | 2/2（100.0%） |
| 每题平均工具调用 | 2.3 | 2.1 | 2.3 |
| 每题平均模型调用 | 5.1 | 5.2 | 5.3 |
| 每题平均 Token | 15439.8 | 11566.8 | 12073.5 |
| 耗时中位 / P90 | 13 s / 44 s | 13 s / 45 s | 13 s / 44 s |

## 逐题

| 题目 | old-tavily | old-exa | new-exa |
| --- | --- | --- | --- |
| direct-rrf | 2/2 通过，事实 4/4 | 1/2 通过（EXECUTION_FAILED），事实 2/4 | 2/2 通过，事实 4/4 |
| direct-vector-storage | 2/2 通过，事实 4/4 | 2/2 通过，事实 4/4 | 2/2 通过，事实 4/4 |
| direct-hashmap | 2/2 通过，事实 6/6 | 2/2 通过，事实 6/6 | 2/2 通过，事实 6/6 |
| local-retention | 2/2 通过，事实 4/4 | 2/2 通过，事实 4/4 | 2/2 通过，事实 4/4 |
| local-hnsw-params | 2/2 通过，事实 4/4 | 2/2 通过，事实 4/4 | 2/2 通过，事实 4/4 |
| local-incident-followup | 2/2 通过，事实 10/10 | 2/2 通过，事实 10/10 | 2/2 通过，事实 10/10 |
| local-upgrade-undecided | 2/2 通过，事实 2/2 | 2/2 通过，事实 2/2 | 2/2 通过，事实 2/2 |
| local-absent | 2/2 通过，事实 0/0 | 2/2 通过，事实 0/0 | 2/2 通过，事实 0/0 |
| both-pg13-support | 2/2 通过，事实 6/6 | 2/2 通过，事实 6/6 | 0/2 通过（EVIDENCE_REJECTED），事实 2/6 |
| both-hnsw-defaults | 2/2 通过，事实 10/10 | 2/2 通过，事实 10/10 | 2/2 通过，事实 10/10 |
| web-mcp-streamable-http | 2/2 通过，事实 4/4 | 2/2 通过，事实 4/4 | 2/2 通过，事实 4/4 |
| web-spring-ai-ga | 2/2 通过，事实 2/2 | 2/2 通过，事实 2/2 | 2/2 通过，事实 2/2 |
| web-pgvector-hnsw-dims | 1/2 通过（UNCITED_CLAIM），事实 4/4 | 2/2 通过，事实 4/4 | 2/2 通过，事实 4/4 |
| web-spring-boot-latest | 0/2 通过（NO_EVIDENCE、MISSING_FACT），事实 1/4 | 2/2 通过，事实 4/4 | 1/2 通过（MISSING_FACT），事实 3/4 |
| web-pg-isolation | 1/2 通过（JUDGE_FAILED），事实 4/8 | 2/2 通过，事实 8/8 | 2/2 通过，事实 8/8 |
| bad-latest-version-acceptance | 0/2 通过（EVIDENCE_REJECTED），事实 3/12 | 0/2 通过（EVIDENCE_REJECTED），事实 3/12 | 0/2 通过（EVIDENCE_REJECTED），事实 5/12 |
| web-pg-support-status | 1/2 通过（CONTRADICTED_FACT），事实 5/6 | 2/2 通过，事实 6/6 | 2/2 通过，事实 6/6 |
| web-milvus-diskann-hnsw | 0/2 通过（MISSING_FACT），事实 1/4 | 1/2 通过（MISSING_FACT），事实 2/4 | 2/2 通过，事实 4/4 |
| web-pgvector-hnsw-ivfflat | 0/2 通过（NO_EVIDENCE），事实 0/6 | 2/2 通过，事实 6/6 | 2/2 通过，事实 6/6 |
| web-false-premise-asf | 0/2 通过（NO_EVIDENCE），事实 0/2 | 0/2 通过（NO_EVIDENCE、MISSING_FACT），事实 0/2 | 2/2 通过，事实 2/2 |

## 相对 old-tavily 的变化

### old-exa

- 由未通过变为通过：web-pgvector-hnsw-dims, web-spring-boot-latest, web-pg-isolation, web-pg-support-status, web-pgvector-hnsw-ivfflat
- 由通过变为未通过：direct-rrf

### new-exa

- 由未通过变为通过：web-pgvector-hnsw-dims, web-pg-isolation, web-pg-support-status, web-milvus-diskann-hnsw, web-pgvector-hnsw-ivfflat, web-false-premise-asf
- 由通过变为未通过：both-pg13-support

## 坏例

| 题目 | old-tavily | old-exa | new-exa |
| --- | --- | --- | --- |
| bad-latest-version-acceptance | 0/2 通过（EVIDENCE_REJECTED），事实 3/12 | 0/2 通过（EVIDENCE_REJECTED），事实 3/12 | 0/2 通过（EVIDENCE_REJECTED），事实 5/12 |
