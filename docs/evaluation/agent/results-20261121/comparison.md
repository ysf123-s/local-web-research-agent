# 评测对比

| 指标 | agent-baseline | agent-low | pipeline-low | agent-medium |
| --- | --- | --- | --- | --- |
| 运行编号 | agent-baseline-20261121-044520 | agent-low-20261121-042821 | pipeline-low-20261121-050357 | agent-medium-20261121-052102 |
| 配置 | spring.ai.openai.chat.options.reasoning-effort=low<br>research.execution.max-tool-calls=12<br>database=research_agent<br>research.web-search.fallback-provider=exa<br>research.execution.max-concurrency=3<br>research.evaluation.judge-reasoning-effort=medium<br>research.web-search.provider=tavily<br>spring.ai.openai.chat.options.model=gpt-6.1-sol<br>research.execution.max-task-retries=1<br>research.execution.task-mode=agent | research.execution.max-tool-calls=12<br>spring.ai.openai.chat.options.reasoning-effort=low<br>database=research_agent<br>research.web-search.fallback-provider=exa<br>research.execution.max-concurrency=3<br>research.evaluation.judge-reasoning-effort=medium<br>research.web-search.provider=tavily<br>spring.ai.openai.chat.options.model=gpt-6.1-sol<br>research.execution.max-task-retries=1<br>research.execution.task-mode=agent | research.execution.max-tool-calls=12<br>spring.ai.openai.chat.options.reasoning-effort=low<br>database=research_agent<br>research.web-search.fallback-provider=exa<br>research.execution.max-concurrency=3<br>research.evaluation.judge-reasoning-effort=medium<br>research.web-search.provider=tavily<br>spring.ai.openai.chat.options.model=gpt-6.1-sol<br>research.execution.max-task-retries=1<br>research.execution.task-mode=pipeline | spring.ai.openai.chat.options.reasoning-effort=medium<br>research.execution.max-tool-calls=12<br>database=research_agent<br>research.web-search.fallback-provider=exa<br>research.execution.max-concurrency=3<br>research.evaluation.judge-reasoning-effort=medium<br>research.web-search.provider=tavily<br>spring.ai.openai.chat.options.model=gpt-6.1-sol<br>research.execution.max-task-retries=1<br>research.execution.task-mode=agent |
| 通过率 | 23/40（57.5%） | 27/40（67.5%） | 26/40（65.0%） | 30/40（75.0%） |
| 执行完成率 | 40/40（100.0%） | 40/40（100.0%） | 40/40（100.0%） | 39/40（97.5%） |
| 路线正确率 | 40/40（100.0%） | 40/40（100.0%） | 40/40（100.0%） | 39/40（97.5%） |
| 必要事实覆盖率 | 65/102（63.7%） | 73/102（71.6%） | 75/102（73.5%） | 85/102（83.3%） |
| 矛盾事实 | 2 | 2 | 2 | 0 |
| 结论忠实度（严格） | 41/43（95.3%） | 41/48（85.4%） | 47/55（85.5%） | 54/62（87.1%） |
| 无引用结论 | 1/44（2.3%） | 2/50（4.0%） | 1/56（1.8%） | 0/62（0.0%） |
| 无效引用编号 | 0/48（0.0%） | 0/56（0.0%） | 0/63（0.0%） | 0/73（0.0%） |
| 应拒答题正确 | 2/2（100.0%） | 2/2（100.0%） | 2/2（100.0%） | 2/2（100.0%） |
| 每题平均工具调用 | 2.5 | 2.3 | 1.8 | 3.1 |
| 每题平均模型调用 | 5.3 | 5.0 | 3.7 | 6.6 |
| 每题平均 Token | 30507.6 | 37628.5 | 13010.5 | 19709.4 |
| 耗时中位 / P90 | 16 s / 46 s | 13 s / 48 s | 14 s / 48 s | 23 s / 64 s |

## 逐题

| 题目 | agent-baseline | agent-low | pipeline-low | agent-medium |
| --- | --- | --- | --- | --- |
| direct-rrf | 2/2 通过，事实 4/4 | 2/2 通过，事实 4/4 | 2/2 通过，事实 4/4 | 1/2 通过（EXECUTION_FAILED），事实 2/4 |
| direct-vector-storage | 2/2 通过，事实 4/4 | 2/2 通过，事实 4/4 | 2/2 通过，事实 4/4 | 2/2 通过，事实 4/4 |
| direct-hashmap | 2/2 通过，事实 6/6 | 2/2 通过，事实 6/6 | 2/2 通过，事实 6/6 | 2/2 通过，事实 6/6 |
| local-retention | 2/2 通过，事实 4/4 | 2/2 通过，事实 4/4 | 2/2 通过，事实 4/4 | 2/2 通过，事实 4/4 |
| local-hnsw-params | 2/2 通过，事实 4/4 | 2/2 通过，事实 4/4 | 2/2 通过，事实 4/4 | 2/2 通过，事实 4/4 |
| local-incident-followup | 1/2 通过（EVIDENCE_REJECTED），事实 9/10 | 2/2 通过，事实 10/10 | 2/2 通过，事实 10/10 | 2/2 通过，事实 10/10 |
| local-upgrade-undecided | 2/2 通过，事实 2/2 | 2/2 通过，事实 2/2 | 2/2 通过，事实 2/2 | 2/2 通过，事实 2/2 |
| local-absent | 2/2 通过，事实 0/0 | 2/2 通过，事实 0/0 | 2/2 通过，事实 0/0 | 2/2 通过，事实 0/0 |
| both-pg13-support | 1/2 通过（EVIDENCE_REJECTED），事实 4/6 | 1/2 通过（EVIDENCE_REJECTED），事实 4/6 | 2/2 通过，事实 6/6 | 2/2 通过，事实 6/6 |
| both-hnsw-defaults | 1/2 通过（UNCITED_CLAIM），事实 7/10 | 2/2 通过，事实 10/10 | 1/2 通过（EVIDENCE_REJECTED），事实 8/10 | 1/2 通过（MISSING_FACT），事实 7/10 |
| web-mcp-streamable-http | 0/2 通过（NO_EVIDENCE、MISSING_FACT），事实 1/4 | 2/2 通过，事实 4/4 | 1/2 通过（MISSING_FACT），事实 3/4 | 2/2 通过，事实 4/4 |
| web-spring-ai-ga | 2/2 通过，事实 2/2 | 2/2 通过，事实 2/2 | 2/2 通过，事实 2/2 | 2/2 通过，事实 2/2 |
| web-pgvector-hnsw-dims | 0/2 通过（NO_EVIDENCE），事实 0/4 | 2/2 通过，事实 4/4 | 0/2 通过（UNCITED_CLAIM、MISSING_FACT），事实 0/4 | 2/2 通过，事实 4/4 |
| web-spring-boot-latest | 0/2 通过（MISSING_FACT、NO_EVIDENCE），事实 0/4 | 0/2 通过（MISSING_FACT、NO_EVIDENCE），事实 1/4 | 0/2 通过（NO_EVIDENCE），事实 0/4 | 0/2 通过（MISSING_FACT），事实 1/4 |
| web-pg-isolation | 2/2 通过，事实 8/8 | 2/2 通过，事实 8/8 | 2/2 通过，事实 8/8 | 2/2 通过，事实 8/8 |
| bad-latest-version-acceptance | 0/2 通过（EVIDENCE_REJECTED），事实 0/12 | 0/2 通过（UNCITED_CLAIM、EVIDENCE_REJECTED），事实 2/12 | 0/2 通过（EVIDENCE_REJECTED），事实 3/12 | 0/2 通过（EVIDENCE_REJECTED），事实 8/12 |
| web-pg-support-status | 0/2 通过（CONTRADICTED_FACT），事实 4/6 | 0/2 通过（CONTRADICTED_FACT），事实 4/6 | 0/2 通过（CONTRADICTED_FACT），事实 4/6 | 2/2 通过，事实 6/6 |
| web-milvus-diskann-hnsw | 0/2 通过（MISSING_FACT），事实 0/4 | 0/2 通过（MISSING_FACT），事实 0/4 | 0/2 通过（MISSING_FACT），事实 1/4 | 0/2 通过（MISSING_FACT），事实 1/4 |
| web-pgvector-hnsw-ivfflat | 2/2 通过，事实 6/6 | 0/2 通过（NO_EVIDENCE），事实 0/6 | 2/2 通过，事实 6/6 | 2/2 通过，事实 6/6 |
| web-false-premise-asf | 0/2 通过（NO_EVIDENCE），事实 0/2 | 0/2 通过（NO_EVIDENCE），事实 0/2 | 0/2 通过（NO_EVIDENCE），事实 0/2 | 0/2 通过（NO_EVIDENCE），事实 0/2 |

## 相对 agent-baseline 的变化

### agent-low

- 由未通过变为通过：local-incident-followup, both-hnsw-defaults, web-mcp-streamable-http, web-pgvector-hnsw-dims
- 由通过变为未通过：web-pgvector-hnsw-ivfflat

### pipeline-low

- 由未通过变为通过：local-incident-followup, both-pg13-support
- 由通过变为未通过：无

### agent-medium

- 由未通过变为通过：local-incident-followup, both-pg13-support, web-mcp-streamable-http, web-pgvector-hnsw-dims, web-pg-support-status
- 由通过变为未通过：direct-rrf

## 坏例

| 题目 | agent-baseline | agent-low | pipeline-low | agent-medium |
| --- | --- | --- | --- | --- |
| bad-latest-version-acceptance | 0/2 通过（EVIDENCE_REJECTED），事实 0/12 | 0/2 通过（UNCITED_CLAIM、EVIDENCE_REJECTED），事实 2/12 | 0/2 通过（EVIDENCE_REJECTED），事实 3/12 | 0/2 通过（EVIDENCE_REJECTED），事实 8/12 |
