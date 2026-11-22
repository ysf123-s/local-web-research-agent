# 本地知识库与网页研究 Agent

将复杂问题拆成检索任务，结合本地文档和网页证据生成带来源引用的回答，支持多轮会话、停止和异常恢复。

技术栈：Java 17、Spring Boot 3.5.10、Spring AI 1.1.2（含 MCP Server）、Spring AI Alibaba Graph 1.1.2.3、MyBatis、PostgreSQL / pgvector、Next.js。

## 主要能力

- **研究编排**：DIRECT、SIMPLE、DEEP 三种流程；DEEP 拆分 2～4 个任务，按依赖分批执行，限制工具调用、内部重试和定向修复次数。子任务可选固定流水线或 Function Calling（`task-mode=agent`）：模型自主检索、换词、读页，受步数、读页数和整轮工具额度三重限制，结束后仍经任务验收。
- **Skills**：版本核实、对比、本地笔记、数值上限 4 个技巧，渐进式披露，模型按需调用 `read_skill` 才加载正文。
- **任务验收**：逐任务判断证据是否满足完成标准；只确认了部分条件时，验收点名的资料进入最终回答，缺口列为未能确认。所有模型调用注入当天日期，按官方发布页判断当前最新版本。
- **本地与网页检索**：本地资料父子分块，向量与关键词双路召回后用 RRF 融合；网页搜索返回可读片段，按需读取正文，引用关联实际展示的证据。
- **上下文管理**：对话、工具和模型调用按事件保存；一次执行内复用历史，按 Token 预算滚动压缩，保留原始记录。
- **异常恢复**：图检查点与任务进度分别持久化；恢复时复用已经保存的资料、结果和原轮预算，已落库的完整回答直接复用。
- **并发协调**：PostgreSQL advisory lock 限制同一会话同时执行；行锁事务协调停止与回答提交，唯一约束实现回答幂等保存。
- **进度推送**：SSE 推送搜索、读页、技巧和模型调用等执行步骤，事件编号即数据库编号，断线按 `Last-Event-ID` 续传；前端逐条显示，推送断开时退回轮询。
- **MCP Server**：`/mcp` 无状态 Streamable HTTP，提供 `start_research`、`get_research_result`、`search_local_sources`、`ingest_source`；按客户端 API Key（配置只存 SHA-256）认证，校验 Origin，按工具授权，会话按客户端隔离，每次调用写审计表。
- **端到端评测**：冻结题集、模型裁判、跑题前确定的通过规则与失败归因，支持续跑、重判和多变体对比。

主动停止会终止本轮；异常中断且存在有效保存点的轮次可以手动恢复。尚未保存的外部调用可能在恢复时重发。

## 快速启动

需要 Java 17、Maven、Node.js 20.9+ 和 Docker Compose。模型与搜索服务需要自行配置 API 凭据。

1. 将 `.env.example` 复制为 `.env`，填写 PostgreSQL、OpenAI 兼容聊天服务、DashScope Embedding、Tavily 和 Exa 的配置。
2. 启动本地数据库：

```bash
docker compose up -d postgres
```

3. 将 `.env` 中的值加载到当前进程环境。PowerShell 示例：

```powershell
Get-Content .env | Where-Object { $_ -match '^\w+=' } | ForEach-Object {
    $key, $value = $_ -split '=', 2
    Set-Item -Path "Env:$key" -Value $value
}
mvn spring-boot:run
```

后端默认端口为 8080。应用启动时初始化业务表与向量表。

4. 启动前端：

```bash
cd frontend
npm ci
npm run dev
```

打开 `http://localhost:3000`。前端通过 `RESEARCH_API_URL` 连接后端，见 `frontend/.env.example`。

`.env` 由 Docker Compose 自动读取；直接运行 Maven 时，需要先将变量加载到进程环境。

## 主要接口

| 接口 | 用途 |
| --- | --- |
| `GET /research/ask` | 提交问题并创建研究轮次 |
| `GET /research/status` | 查询执行状态和恢复条件 |
| `GET /research/events` | SSE 推送本轮执行步骤，支持 `Last-Event-ID` 续传 |
| `POST /research/stop` | 请求终止本轮 |
| `POST /research/resume` | 从有效保存点继续原轮 |
| `POST /research/sources` | 导入纯文本或 Markdown 资料 |
| `GET /research/sources/search` | 查询向量检索结果 |
| `GET /research/threads`、`GET /research/messages` | 分页查询历史 |
| `POST /mcp` | MCP 工具端点；配置 `research.mcp.clients` 之前，所有请求返回 401 |

MCP 客户端配置：在 `application.yml` 的 `research.mcp.clients` 中为每个客户端写 `id`、API Key 的 SHA-256（`key-sha256`）和允许的工具（`tools`），客户端请求带 `Authorization: Bearer <Key>`。后端默认只监听本机，远程客户端可经 SSH 隧道连接。

## 检索质量评测

2026-11-10，使用本项目四份技术文档、29 个父章节，自建并提前冻结 15 道题及答案章节标注。精确术语、语义改述、相似内容辨别各 5 题，调用真实 Embedding 与 PostgreSQL 检索。

| 指标 | 纯向量 | RRF 混合 |
| --- | --- | --- |
| Top-5 章节命中，预定主指标 | 14/15（93.3%） | 14/15（93.3%） |
| 首位章节命中，补充排名统计 | 11/15（73.3%） | 14/15（93.3%） |

融合把三道题的正确章节提前到首位，Top-5 题目覆盖保持相同。该结果描述这份自建小题集上的检索排序，未评估生成回答的正确率。

题集、支持原文、候选排名和执行脚本见 [评测目录](docs/evaluation/)。

## 回答质量评测

2026-11-21，在服务器上用冻结的 20 道题（51 条必要事实，含 3 份虚构本地资料）跑完整研究链路，每题 2 次，配置的聊天模型同时作为裁判，逐条判断必要事实是否覆盖、带引用的结论是否被所引资料支持。

| 变体 | 通过 | 必要事实覆盖 | 无效引用 | 耗时中位 |
| --- | --- | --- | --- | --- |
| 验收修复前（agent，low） | 23/40（57.5%） | 63.7% | 0 | 16 s |
| 修复后（agent，low） | 27/40（67.5%） | 71.6% | 0 | 13 s |
| 修复后（pipeline，low） | 26/40（65.0%） | 73.5% | 0 | 14 s |
| 修复后（agent，medium） | 30/40（75.0%） | 83.3% | 0 | 23 s |

样本小，修复前后的总体差距在样本误差范围内；验收修复主要影响的 4 道 DEEP 题通过 3/8 → 5/8。子任务模式只影响 DEEP 题，agent 与 pipeline 真正不同的只有 6 次运行，各通过 3 次，看不出质量差别；DEEP 题 agent 的模型调用约为 pipeline 的 2.2 倍。（更正：此前写的“agent 每题 Token 约 2.1 倍”不成立——模型中转接口每次请求多计的约 4,300 Token 前缀在运行中途消失，各变体的 Token 不可比，详见评测说明。）

同日晚上针对共同失败的网页题做了第二轮改动：网页搜索改用 Exa 为主（`research.web-search.provider: exa`，`fallback-provider: tavily`）；网页正文抽取的表格按行读取并带表头，段落按“补上未命中的查询词”逐个挑选，版本号作为查询词按完整数字匹配；最终回答在问题前提没有证据时明确指出，并补充“当前最新”的判断规则；入口分类格式错误时重试一次。

| 变体（agent，low） | 通过 | 必要事实覆盖 | 严格忠实度 | 无效引用 |
| --- | --- | --- | --- | --- |
| 旧代码 + Tavily | 27/40 | 74/102 | 45/53 | 2 |
| 旧代码 + Exa（同一窗口重跑） | 30/40 | 85/102 | 51/55 | 2 |
| 新代码 + Exa | 36/40 | 95/102 | 64/65 | 0 |

同样的旧代码加 Exa 两轮相差 4 次通过，提升幅度不宜说死；错误前提题由 0/2 变为每轮 2/2 是最确定的变化。

第三轮（2026-11-22）针对剩下的“最新版本”类失败：逐条对照事件档案发现，搜索片段里已有答案（版本表的新版本行、博客发布日期、CHANGELOG 中的版本与日期），读取正文后证据只保留正文抽取结果，抽取又没取到这些内容。改为把搜索片段逐行对回本次读到的网页，补回对应段落；定义列表、带标签的短列表、Markdown 标题与列表整体成块；GitHub 的 Releases、标签和单个发布页改读同仓库的 Atom 订阅（按版本号给出最高正式版本、单列预发布，不看可能落后的 Latest 标记），文件页改读原始文件。

| 变体（agent，low，Exa） | 通过 | 必要事实覆盖 | 严格忠实度 | 无效引用 |
| --- | --- | --- | --- | --- |
| 第二轮代码 | 34/40 | 89/102 | 60/63 | 0 |
| 第三轮代码 | 36/40 | 96/102 | 63/64 | 0 |

两个变体紧挨着跑。“最新版本”坏例第一次通过（1/2，事实 11/12，此前各变体从未通过），另一次只缺 Milvus 的索引类型；每题只跑 2 次，波动仍大。题集、通过规则、失败分析和原始结果见 [回答质量评测](docs/evaluation/agent/)。

## 阅读与验证

- [项目结构和流程](方向确认.md)
- [上下文与恢复](context-strategy.md)
- [数据库表](数据库表说明.md)
- [当前能力与路线](改进路线图.md)
- [本次发布验证](docs/publication-validation.md)

```bash
mvn test
cd frontend
npm run lint
npm run build
```

真实外部服务测试需要对应的显式开关与凭据；普通单元测试不要求聊天或搜索 API。
