# 本地研究助手前端

使用 [assistant-ui](https://github.com/assistant-ui/assistant-ui)（MIT）、TypeScript、React 和 Next.js，通过 [External Store Runtime](https://www.assistant-ui.com/docs/runtimes/custom/external-store) 连接 Java 后端。模型密钥由后端管理。

## 启动

先启动 PostgreSQL 和 Java 后端，默认地址为 `http://127.0.0.1:8080`。需要 Node.js 20.9+。

在前端目录运行：

```powershell
Set-Location 'D:\桌面文件\local-web-research-agent\frontend'
npm ci
npm run dev
```

访问 <http://localhost:3000>。Windows CMD 跨盘进入目录使用 `cd /d`。

后端地址不同：复制 `.env.example` 为 `.env.local`，设置 `RESEARCH_API_URL` 后重启前端。生产构建前设置该值，代理地址会写入构建产物。

检查和生产启动：

```powershell
npm run lint
npm test
npm run build
npm start
```

## 功能与使用规则

- 提问、连续追问、Markdown 回答、复制及来源链接。
- 资料入库支持粘贴文本或选择不超过 5 MB 的 txt、Markdown、HTML；后端分块、生成 Embedding 并写入 pgvector。
- 研究期间显示状态与调用数，并通过 SSE 实时列出执行步骤（搜索、读页、研究技巧、模型调用，及其结果或失败原因）；推送断开时按原间隔轮询状态，推送正常时轮询放慢到 4 倍间隔。停止确认后可提新问题，可恢复轮次需手动点击继续。
- 桌面侧栏和手机历史按钮显示会话；支持新建、切回、会话及消息分页、刷新和重开页面。
- 历史消息与引用从数据库读取；浏览器只保存当前会话编号及页面/在途状态。打开中断会话不会自动重新执行。
- 运行或停止确认期间不能切换会话。在途外部调用可能需要先返回；连接断开后仍查询后端状态。

## 调用链与边界

聊天操作 → ResearchSession → `/api/research/*` → Next.js rewrite → Java `/research/*`。进度推送用浏览器 EventSource 连 `/api/research/events`，同样经 rewrite 转发；后端响应带 `Cache-Control: no-transform`，Next.js 的 gzip 不会缓冲事件。

历史列表和消息分别调用 `/research/threads`、`/research/messages`，默认每页 30 个会话、50 条消息；切换后迟到响应不会覆盖当前会话。

回答仍在整轮结束后一次显示（推送的是执行步骤，不是回答文字），尚无逐字流式输出、账号隔离、会话删除/重命名或搜索。后端接口更新需重启 Java，生产前端更新需重新构建。

已有状态测试、构建与受控浏览器验证；完整真实供应商组合仍待验证。结果见 [项目进度](../改进路线图.md)，过程见 [变更记录](../CHANGELOG.md)，第三方许可见 [THIRD_PARTY_NOTICES](THIRD_PARTY_NOTICES.md)。
