# 检索质量对照

题集在检索前冻结：4 份项目技术文档、29 个父章节、15 道题。三类问题各 5 道，答案章节与支持原文见 `questions.json`。

| 指标 | 纯向量 | RRF 混合 |
| --- | --- | --- |
| Top-5 章节命中，预定主指标 | 14/15 | 14/15 |
| 首位章节命中，补充统计 | 11/15 | 14/15 |

关键词与向量各取 8 个候选，RRF 的 k=60，按父章节合并。两种方案共享同一次实际向量召回，统一比较前 5 个章节。使用 qwen3.7-text-embedding-flash、1024 维向量、真实 PostgreSQL 和现有关键词 SQL；小语料按精确余弦距离检索。

三道语义改述题的正确章节从第 5、2、2 位提前到首位。S4“资料修改后重新上传的写删顺序”两路均未命中前 5：正确章节向量排名第 8，关键词通道未返回候选。原题和标注未在看到结果后修改。

这是助手依据文档原文标注的自建小题集，尚未经独立人工复核；未评估生成回答正确率或 HNSW 大规模性能。

## 文件

- `questions.json`：问题、答案章节、支持原文。
- `corpus-fixture.json`：生产分块代码生成的固定语料。
- `frozen-manifest.json`：检索前冻结的题集与语料 SHA256。
- `per-question-results.csv`：逐题排名与命中结果。
- `quality-summary.json`：主指标与补充统计。
- `retrieval-quality-results.json`：候选、分数及真实 Embedding 返回。
- `indexed-vectors.json`：本次临时表中的实际向量。
- `RetrievalQualityBench.java`：执行脚本。

## 复跑

先按根目录 README 配置 PostgreSQL、模型与 API 环境变量，再在项目根目录执行：

```powershell
mvn test-compile dependency:build-classpath -Dmdep.outputFile=target/evaluation-classpath.txt
$cp = 'target/classes;target/test-classes;' + (Get-Content target/evaluation-classpath.txt -Raw).Trim()
java -Dfile.encoding=UTF-8 --class-path $cp docs/evaluation/RetrievalQualityBench.java
```

脚本使用会话级临时表，不写业务表；会调用真实 Embedding API。设置了 `HTTPS_PROXY` 时使用相应代理。复跑结果取决于所配置的 Embedding 服务版本，原始数据请在复跑前备份。
