"use client";

import { RefreshCwIcon, XIcon } from "lucide-react";
import { Button } from "@/components/ui/button";
import type { ResearchSession, SessionState } from "@/lib/research-session";

export function ChatHistory({ session, state, open, onClose }: {
  session: ResearchSession; state: SessionState; open: boolean; onClose: () => void;
}) {
  return <>
    {open && <button aria-label="关闭历史会话遮罩" onClick={onClose} className="fixed inset-0 z-40 bg-black/30 lg:hidden" />}
    <aside aria-label="历史会话" className={`${open ? "flex" : "hidden"} fixed inset-y-0 left-0 z-50 w-64 shrink-0 flex-col border-r bg-background lg:static lg:z-auto lg:flex`}>
      <div className="flex items-center justify-between border-b px-4 py-3">
        <h2 className="text-sm font-semibold">历史会话</h2>
        <div className="flex items-center gap-1">
          <Button variant="ghost" size="icon-sm" aria-label="刷新会话列表" onClick={() => void session.refreshThreads()} disabled={state.historyLoading}><RefreshCwIcon /></Button>
          <Button variant="ghost" size="icon-sm" aria-label="关闭历史会话" onClick={onClose} className="lg:hidden"><XIcon /></Button>
        </div>
      </div>
      <div className="min-h-0 flex-1 overflow-y-auto p-2">
        {!state.threads.some((thread) => thread.threadId === state.threadId) && <p className="mb-2 rounded-lg bg-muted px-3 py-2 text-sm">当前新会话</p>}
        {state.threads.map((thread) => <button
          key={thread.threadId}
          aria-current={thread.threadId === state.threadId ? "true" : undefined}
          disabled={state.running}
          onClick={() => { void session.selectChat(thread.threadId); onClose(); }}
          className={`mb-1 block w-full rounded-lg px-3 py-2 text-left hover:bg-muted disabled:cursor-not-allowed disabled:opacity-60 ${thread.threadId === state.threadId ? "bg-muted" : ""}`}
        >
          <span className="block truncate text-sm" title={thread.title}>{thread.title}</span>
          <span className="mt-1 block text-xs text-muted-foreground">{new Date(thread.updatedAt).toLocaleString("zh-CN", { month: "numeric", day: "numeric", hour: "2-digit", minute: "2-digit" })}</span>
        </button>)}
        {!state.threads.length && !state.historyLoading && !state.historyError && <p className="px-3 py-4 text-xs text-muted-foreground">发送问题后，会话会保留在这里。</p>}
        {state.historyLoading && <p className="px-3 py-2 text-xs text-muted-foreground" role="status">正在加载会话…</p>}
        {state.historyError && <p className="px-3 py-2 text-xs text-destructive" role="alert">{state.historyError}</p>}
        {state.threadsNextBeforeId && <Button variant="ghost" className="w-full" disabled={state.historyLoading} onClick={() => void session.refreshThreads(true)}>更多会话</Button>}
      </div>
      <p className="border-t px-4 py-3 text-xs text-muted-foreground">{state.running ? "研究执行中，完成或停止后可切换。" : "会话从本地服务的数据库读取。"}</p>
    </aside>
  </>;
}
