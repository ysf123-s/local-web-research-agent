# 变更记录

## 2026-11-21

- DEEP 子任务新增 Function Calling 模式（`research.execution.task-mode=agent`），带步数、读页数和整轮工具额度上限；新增 4 个按需加载的 Skills。
- 新增 SSE 执行步骤推送（`GET /research/events`，可断点续传）及前端步骤展示；所有模型调用注入当天日期；模型 HTTP 客户端设连接与读取超时。
- 新增 MCP Server（`/mcp`，4 个工具），含 API Key 认证、Origin 校验、工具授权、会话隔离和调用审计表 `mcp_audit`。
- 任务验收支持部分确认：验收点名的资料进入最终回答，缺口列为未能确认；执行器结束说明点名的证据排在验收前面。
- 新增端到端回答质量评测（冻结题集、模型裁判、失败归因、对比报告）及 2026-11-21 的评测结果，见 `docs/evaluation/agent/`。
- 配置模板新增推理强度、子任务模式、agent 上限和 MCP 客户端示例；验证记录见 `docs/publication-validation.md`。

## 2026-11-10

- 发布当前功能快照，补充项目用途、启动说明及配置模板。
- 运行凭据通过环境变量提供，示例服务端口绑定本机回环地址。
- 验证命令及结果记录于 `docs/publication-validation.md`。
