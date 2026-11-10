# 本地知识库与网页研究 Agent

将复杂问题拆成检索任务，结合本地文档和网页证据生成带来源引用的回答，支持多轮会话、停止和异常恢复。

技术栈：Java 17、Spring Boot 3.5.10、Spring AI 1.1.2、Spring AI Alibaba Graph 1.1.2.3、MyBatis、PostgreSQL / pgvector、Next.js。

## 主要能力

- **研究编排**：DIRECT、SIMPLE、DEEP 三种流程；DEEP 拆分 2～4 个任务，按依赖分批执行，限制工具调用、内部重试和定向修复次数。
- **本地与网页检索**：本地资料父子分块，向量与关键词双路召回后用 RRF 融合；网页搜索返回可读片段，按需读取正文，引用关联实际展示的证据。
- **上下文管理**：对话、工具和模型调用按事件保存；一次执行内复用历史，按 Token 预算滚动压缩，保留原始记录。
- **异常恢复**：图检查点与任务进度分别持久化；恢复时复用已经保存的资料、结果和原轮预算，已落库的完整回答直接复用。
- **并发协调**：PostgreSQL advisory lock 限制同一会话同时执行；行锁事务协调停止与回答提交，唯一约束实现回答幂等保存。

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
| `POST /research/stop` | 请求终止本轮 |
| `POST /research/resume` | 从有效保存点继续原轮 |
| `POST /research/sources` | 导入纯文本或 Markdown 资料 |
| `GET /research/sources/search` | 查询向量检索结果 |
| `GET /research/threads`、`GET /research/messages` | 分页查询历史 |

## 检索质量评测

2026-11-10，使用本项目四份技术文档、29 个父章节，自建并提前冻结 15 道题及答案章节标注。精确术语、语义改述、相似内容辨别各 5 题，调用真实 Embedding 与 PostgreSQL 检索。

| 指标 | 纯向量 | RRF 混合 |
| --- | --- | --- |
| Top-5 章节命中，预定主指标 | 14/15（93.3%） | 14/15（93.3%） |
| 首位章节命中，补充排名统计 | 11/15（73.3%） | 14/15（93.3%） |

融合把三道题的正确章节提前到首位，Top-5 题目覆盖保持相同。该结果描述这份自建小题集上的检索排序，未评估生成回答的正确率。

题集、支持原文、候选排名和执行脚本见 [评测目录](docs/evaluation/)。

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
