"use client";

import { AssistantRuntimeProvider, useExternalStoreRuntime, type ThreadMessageLike } from "@assistant-ui/react";
import { useEffect, useState, useSyncExternalStore } from "react";
import { HistoryIcon, PlusIcon, RefreshCwIcon, SearchIcon } from "lucide-react";
import { Thread } from "@/components/thread.aui";
import { SourceIndexer } from "@/components/source-indexer";
import { ChatHistory } from "@/components/chat-history";
import { ResearchActivity } from "@/components/research-activity";
import { Button } from "@/components/ui/button";
import { researchApi } from "@/lib/research-api";
import { ResearchSession, type ChatMessage } from "@/lib/research-session";

// 转换为 assistant-ui 需要的展示格式，来源引用保存在消息元数据中。
const convertMessage = (message: ChatMessage): ThreadMessageLike => ({
  id: message.id,
  role: message.role,
  content: message.text,
  createdAt: new Date(message.createdAt),
  status: message.role === "assistant"
    ? message.pending ? { type: "running" } : { type: "complete", reason: "stop" }
    : undefined,
  metadata: { custom: { sources: message.sources ?? [], stopped: message.stopped ?? false } },
});

const statusLabels: Record<string, string> = {
  RUNNING: "正在研究", STOPPING: "正在停止，等待当前调用结束", STOPPED: "本轮已停止",
  COMPLETED: "本轮已完成", RESUMABLE: "研究中断，可以继续", NO_CHECKPOINT: "本轮没有可恢复的保存点",
  SUCCESS: "本轮已完成", PARTIAL: "本轮部分完成",
  UNRECOVERABLE_RESULT: "保存结果无法恢复", SUPERSEDED: "该轮已被新问题替代", FAILED: "本轮执行失败",
};

export function Assistant() {
  // ResearchSession 管理请求和状态，React 订阅变化后更新界面。
  const [session] = useState(() => new ResearchSession(researchApi));
  const [historyOpen, setHistoryOpen] = useState(false);
  const state = useSyncExternalStore(session.subscribe, session.getSnapshot, session.getSnapshot);
  useEffect(() => {
    let storage: Storage | undefined;
    let preferences: Storage | undefined;
    try { storage = window.sessionStorage; } catch { /* 浏览器存储为可选功能。 */ }
    try { preferences = window.localStorage; } catch { /* 仍可从服务器读取历史会话。 */ }
    return session.connect(storage, preferences);
  }, [session]);

  // 将现有会话状态和发送、停止操作接到 assistant-ui 聊天组件。
  const runtime = useExternalStoreRuntime<ChatMessage>({
    messages: state.messages,
    convertMessage,
    isRunning: state.running,
    isDisabled: !state.ready || state.messagesLoading,
    isSendDisabled: state.running || state.messagesLoading || !!state.status?.can_resume,
    onNew: async (message) => {
      const question = message.content.filter((part) => part.type === "text").map((part) => part.text).join("\n");
      // HTTP 响应丢失后，Java 后端可能仍在执行；输入框的提交过程必须独立结束，
      // 这样服务器确认完成后，就能根据真实状态重新开放输入。
      void session.ask(question);
    },
    onCancel: session.stop,
  });
  const status = state.status?.resume_status ?? state.status?.execution_status ?? "";
  const savedTasks = state.status?.task_progress?.reduce((total, phase) => total + phase.saved_task_ids.length, 0) ?? 0;
  const label = !state.ready ? "正在连接研究服务" : state.running
    ? statusLabels[status] ?? "正在提交问题"
    : statusLabels[status] ?? "准备就绪";

  return (
    <AssistantRuntimeProvider runtime={runtime}>
      <main className="flex h-dvh flex-col bg-background">
        <header className="flex flex-wrap items-center justify-between gap-3 border-b px-4 py-3 sm:px-6">
          <div className="flex items-center gap-3">
            <Button variant="ghost" size="icon-sm" aria-label="打开历史会话" className="lg:hidden" onClick={() => setHistoryOpen(true)}><HistoryIcon /></Button>
            <div className="flex size-9 items-center justify-center rounded-xl bg-primary text-primary-foreground"><SearchIcon className="size-5" /></div>
            <div><h1 className="text-base font-semibold">本地研究助手</h1><p className="text-xs text-muted-foreground">本地资料 · 网页研究 · 来源引用</p></div>
          </div>
          <div className="flex items-center gap-2">
            <SourceIndexer />
            <Button variant="ghost" size="sm" onClick={() => void session.refresh()} disabled={state.messagesLoading}><RefreshCwIcon className="size-4" />查询状态</Button>
            <Button variant="outline" size="sm" onClick={session.newChat} disabled={state.running || !state.ready}><PlusIcon className="size-4" />新会话</Button>
          </div>
        </header>
        <div className="flex min-h-0 flex-1">
          <ChatHistory session={session} state={state} open={historyOpen} onClose={() => setHistoryOpen(false)} />
          <section className="flex min-w-0 flex-1 flex-col" aria-label="当前会话">
        <div className="border-b bg-muted/30 px-4 py-2 text-sm sm:px-6" role="status" aria-live="polite">
          <div className="flex flex-wrap items-center gap-x-4 gap-y-2">
            <span>{label}</span>
            {state.running && <span className="text-xs text-muted-foreground">工具调用 {state.status?.tool_call_count ?? 0} · 已保存任务 {savedTasks}</span>}
            {state.status?.can_resume && !state.running && <>
              <Button size="sm" variant="outline" onClick={() => void session.resume()}>继续本轮研究</Button>
              <Button size="sm" variant="ghost" onClick={() => void session.stop()}>终止本轮</Button>
            </>}
          </div>
          {state.error && <p className="mt-1 text-destructive" role="alert">{state.error}</p>}
        </div>
        {state.events.length > 0 && <div className="border-b px-4 py-2 sm:px-6"><ResearchActivity events={state.events} status={state.status} running={state.running} streaming={state.streaming} /></div>}
        <div className="min-h-0 flex-1"><Thread key={state.threadId} canLoadOlder={!!state.messagesNextBeforeId} loadingHistory={state.messagesLoading} historyDisabled={state.running} onLoadOlder={() => void session.loadOlder()} /></div>
        <footer className="px-4 pb-2 text-center text-xs text-muted-foreground">执行步骤实时显示，回答在研究结束后显示。历史会话保存在本地服务数据库，可从侧栏重新打开。</footer>
          </section>
        </div>
      </main>
    </AssistantRuntimeProvider>
  );
}
