"use client";

// 改写自 assistant-ui 的 MIT 许可聊天模板，用于对接仅支持文本的 Java 接口。
import {
  ActionBarPrimitive, AuiIf, ComposerPrimitive, MessagePrimitive,
  ThreadPrimitive, useAuiState,
} from "@assistant-ui/react";
import { ArrowDownIcon, ArrowUpIcon, CheckIcon, CopyIcon, SquareIcon } from "lucide-react";
import { MarkdownText } from "@/components/markdown-text";
import { TooltipIconButton } from "@/components/tooltip-icon-button";
import { Button } from "@/components/ui/button";
import { safeSourceUrl, type ResearchSource } from "@/lib/research-api";

export function Thread({ canLoadOlder, loadingHistory, historyDisabled, onLoadOlder }: {
  canLoadOlder?: boolean; loadingHistory?: boolean; historyDisabled?: boolean; onLoadOlder?: () => void;
}) {
  return (
    <ThreadPrimitive.Root className="aui-root flex h-full flex-col">
      <ThreadPrimitive.Viewport className="flex flex-1 flex-col overflow-y-auto scroll-smooth">
        <div className="mx-auto flex w-full max-w-3xl flex-1 flex-col gap-6 px-4 pt-6 sm:px-6">
          {canLoadOlder && <Button variant="ghost" disabled={loadingHistory || historyDisabled} onClick={onLoadOlder}>加载更早消息</Button>}
          {loadingHistory && <p role="status" className="text-center text-sm text-muted-foreground">正在加载聊天记录…</p>}
          <AuiIf condition={(s) => s.thread.isEmpty}>
            <div className="my-auto py-12">
              <h2 className="text-2xl font-semibold tracking-tight">你想研究什么？</h2>
              <p className="mt-3 text-sm leading-7 text-muted-foreground">输入问题，助手会按需要查询本地资料、检索网页，并在回答中给出来源。</p>
            </div>
          </AuiIf>
          <ThreadPrimitive.Messages>
            {({ message }) => message.role === "user" ? <UserMessage /> : <AssistantMessage />}
          </ThreadPrimitive.Messages>
          <ThreadPrimitive.ViewportFooter className="sticky bottom-0 mt-auto flex flex-col gap-3 bg-background pb-4 pt-4">
            <ThreadPrimitive.ScrollToBottom render={<TooltipIconButton tooltip="滚动到底部" variant="outline" className="absolute -top-10 self-center rounded-full disabled:invisible" />}><ArrowDownIcon /></ThreadPrimitive.ScrollToBottom>
            <Composer />
          </ThreadPrimitive.ViewportFooter>
        </div>
      </ThreadPrimitive.Viewport>
    </ThreadPrimitive.Root>
  );
}

function Composer() {
  return (
    <ComposerPrimitive.Root className="rounded-2xl border bg-muted/30 p-3 shadow-sm focus-within:border-ring">
      <ComposerPrimitive.Input aria-label="研究问题" placeholder="输入问题…" rows={2} autoFocus className="max-h-48 min-h-14 w-full resize-none bg-transparent text-base outline-none" />
      <div className="flex items-center justify-between gap-3">
        <span className="text-xs text-muted-foreground">Enter 发送 · Shift + Enter 换行</span>
        <AuiIf condition={(s) => !s.thread.isRunning}>
          <ComposerPrimitive.Send render={<TooltipIconButton tooltip="发送问题" aria-label="发送问题" variant="default" className="rounded-full" />}><ArrowUpIcon /></ComposerPrimitive.Send>
        </AuiIf>
        <AuiIf condition={(s) => s.thread.isRunning}>
          <ComposerPrimitive.Cancel render={<Button aria-label="停止研究" size="sm" />}><SquareIcon className="size-3 fill-current" />停止研究</ComposerPrimitive.Cancel>
        </AuiIf>
      </div>
    </ComposerPrimitive.Root>
  );
}

function UserMessage() {
  const stopped = useAuiState((s) => s.message.metadata.custom.stopped) === true;
  return (
    <MessagePrimitive.Root className="ml-auto max-w-[90%] rounded-2xl bg-muted px-4 py-3 text-sm leading-7 whitespace-pre-wrap wrap-break-word">
      <MessagePrimitive.Parts />
      {stopped && <p className="mt-1 text-xs text-muted-foreground">本轮已停止</p>}
    </MessagePrimitive.Root>
  );
}

function AssistantMessage() {
  return (
    <MessagePrimitive.Root className="min-w-0 text-sm wrap-break-word">
      <AuiIf condition={(s) => s.message.status?.type === "running"}>
        <p className="animate-pulse py-3 text-muted-foreground" role="status">正在研究，请稍候…</p>
      </AuiIf>
      <MessagePrimitive.Parts components={{ Text: MarkdownText }} />
      <Sources />
      <ActionBarPrimitive.Root hideWhenRunning className="mt-2 text-muted-foreground">
        <ActionBarPrimitive.Copy render={<TooltipIconButton tooltip="复制回答" aria-label="复制回答" />}>
          <AuiIf condition={(s) => s.message.isCopied}><CheckIcon /></AuiIf>
          <AuiIf condition={(s) => !s.message.isCopied}><CopyIcon /></AuiIf>
        </ActionBarPrimitive.Copy>
      </ActionBarPrimitive.Root>
    </MessagePrimitive.Root>
  );
}

function Sources() {
  const sources = useAuiState((s) => s.message.metadata.custom.sources) as ResearchSource[] | undefined;
  if (!sources?.length) return null;
  return (
    <details className="mt-4 rounded-xl border px-4 py-3">
      <summary className="cursor-pointer font-medium">引用来源（{sources.length}）</summary>
      <ol className="mt-3 space-y-3 text-sm">
        {sources.map((source, index) => {
          const href = safeSourceUrl(source.url);
          return <li key={`${source.id}-${index}`}>
            <span className="mr-2 text-muted-foreground">[{index + 1}]</span>
            {href ? <a href={href} target="_blank" rel="noopener noreferrer" className="underline underline-offset-4">{source.title || source.url}</a> : <span>{source.title || source.id}（{source.kind === "LOCAL" ? "本地资料" : "未提供可用链接"}）</span>}
          </li>;
        })}
      </ol>
    </details>
  );
}
