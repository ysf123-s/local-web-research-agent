# assistant-ui

本前端采用 assistant-ui 提供的 React 聊天组件。`thread.aui.tsx` 根据官方组件模板精简并改为中文；消息运行状态、来源显示、Java 接口适配与会话管理为本项目编写的代码。

- 项目：<https://github.com/assistant-ui/assistant-ui>
- 文档：<https://www.assistant-ui.com/docs/runtimes/custom/external-store>
- 版本：`@assistant-ui/react` 0.15.25、`@assistant-ui/react-markdown` 0.14.19；实际解析版本由 `package-lock.json` 固定。
- 许可：MIT，完整许可见 `licenses/assistant-ui-MIT.txt`。

## shadcn/ui

`src/components/ui/button.tsx`、`tooltip.tsx` 与主题样式来自 shadcn/ui 生成模板。

- 项目：<https://github.com/shadcn-ui/ui>
- 许可：MIT，完整许可见 `licenses/shadcn-MIT.txt`。

Next.js、React 和其余依赖的许可随对应 npm 包分发。
