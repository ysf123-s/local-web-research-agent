# 发布验证（2026-11-22，第二批）

- 在发布副本（环境变量配置模板）中执行 `mvn -o -q test`：520 项，0 失败，26 项因未提供真实 PostgreSQL 或外部 API 开关而跳过；`mvn -o -q package -DskipTests`：通过。前端未改动。
- 服务器验证（同一代码版本，网页搜索 Exa 为主）：Spring Boot 最新版冒烟答出 4.2.0、2026-11-19；端到端评测与上一版本紧挨着跑，36/40 对 34/40，见 `docs/evaluation/agent/README.md`。
- Gitleaks 对暂存文件扫描：Gitleaks 8.30.1，0 项发现；已知本机凭据与 MCP Key 逐值检查：0 项命中；无服务器地址。

# 发布验证（2026-11-22）

- 在发布副本（环境变量配置模板）中执行 `mvn -o -q test`：508 项，0 失败，26 项因未提供真实 PostgreSQL 或外部 API 开关而跳过；`mvn -o -q package -DskipTests`：通过。前端未改动。
- 服务器验证（同一代码版本，网页搜索 Exa 为主）：错误前提、Milvus 官方文档、表格页（Spring Boot 4.0 OSS 支持截止日）冒烟答对；端到端评测 36/40，见 `docs/evaluation/agent/README.md`。
- Gitleaks 对暂存文件扫描：Gitleaks 8.30.1，0 项发现；已知本机凭据与 MCP Key 逐值检查：0 项命中；无服务器地址。

# 发布验证（2026-11-21）

- 在发布副本（使用本仓库的环境变量配置模板）中执行 `mvn -o -q test`：498 项，0 失败，26 项因未提供真实 PostgreSQL 或外部 API 开关而跳过；`mvn -o -q package -DskipTests`：通过。
- 前端（源码与发布副本一致）：`npm test` 24 项全部通过，`npm run lint` 通过。
- 发布副本中 `EvaluationRunnerTest` 起初失败：模板里的模型名是未设置的环境变量占位符，评测入口读取配置快照时无法解析；测试补传模型名后通过，评测程序本身未改。
- 服务器验证（同一代码版本）：MCP 用官方 Python SDK 2.3.0 验证认证、Origin、工具列表、授权、会话隔离与审计；SSE 经 Next.js 代理逐条到达；停止后状态为 STOPPED。端到端评测结果见 `docs/evaluation/agent/README.md`。
- Gitleaks 8.30.1 对暂存文件扫描：0 项发现；已知本机凭据与 MCP Key 逐值检查：0 项命中；无服务器地址。

# 发布验证（2026-11-10）

- `mvn -o -B -DskipTests package`：通过，包含主代码与测试代码编译及可执行 JAR 打包。
- YAML 配置、Python 脚本语法及公开端口配置检查：通过。
- 本次未运行 Docker Compose，执行环境没有 Docker CLI。
- 本记录描述发布构建；功能与性能证据见相应验证目录。
- Gitleaks 8.30.1 对待发布文件扫描：0 项发现；已知本机凭据逐值检查：0 项命中。
