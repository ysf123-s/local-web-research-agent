"use client";

import { useState, type ChangeEvent, type FormEvent } from "react";
import { Button } from "@/components/ui/button";
import { indexSource } from "@/lib/research-api";

const MAX_SOURCE_BYTES = 5 * 1024 * 1024;

export function SourceIndexer() {
  const [sourceId, setSourceId] = useState("");
  const [sourceType, setSourceType] = useState("LOCAL");
  const [content, setContent] = useState("");
  const [fileName, setFileName] = useState("");
  const [message, setMessage] = useState("");
  const [error, setError] = useState("");
  const [submitting, setSubmitting] = useState(false);

  const readFile = async (event: ChangeEvent<HTMLInputElement>) => {
    const file = event.target.files?.[0];
    if (!file) return;
    setError("");
    setMessage("");
    if (file.size > MAX_SOURCE_BYTES) {
      setError("文件不能超过 5 MB。");
      return;
    }
    setFileName(file.name);
    setSourceId((current) => current || file.name);
    setContent(await file.text());
  };

  const submit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    const id = sourceId.trim();
    const text = content.trim();
    if (!id || !text) {
      setError("请填写资料 ID，并粘贴内容或选择文件。");
      setMessage("");
      return;
    }
    setSubmitting(true);
    setError("");
    setMessage("");
    try {
      const result = await indexSource(id, sourceType, text);
      setMessage(`已入库 ${result.chunkCount} 个文本片段，可用于本地检索。`);
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : "资料入库失败。");
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <details className="relative">
      <summary className="flex h-7 cursor-pointer list-none items-center rounded-lg border px-2.5 text-[0.8rem] font-medium hover:bg-muted [&::-webkit-details-marker]:hidden">
        资料入库
      </summary>
      <div className="absolute right-0 top-full z-30 mt-2 w-[min(90vw,36rem)] rounded-xl border bg-background p-3 shadow-lg">
        <p className="text-sm font-medium">资料入库（生成向量索引）</p>
        <form className="mt-3 grid gap-2" onSubmit={submit}>
          <div className="grid gap-2 sm:grid-cols-[1fr_auto]">
            <input
              aria-label="资料 ID"
              value={sourceId}
              onChange={(event) => setSourceId(event.target.value)}
              placeholder="资料 ID，例如 handbook.md"
              className="h-8 rounded-lg border bg-background px-2 text-sm outline-none focus-visible:ring-2 focus-visible:ring-ring"
            />
            <select
              aria-label="资料类型"
              value={sourceType}
              onChange={(event) => setSourceType(event.target.value)}
              className="h-8 rounded-lg border bg-background px-2 text-sm outline-none focus-visible:ring-2 focus-visible:ring-ring"
            >
              <option value="LOCAL">本地资料</option>
              <option value="WEB">网页资料</option>
            </select>
          </div>
          <input
            aria-label="选择文本文件"
            type="file"
            accept=".txt,.md,.markdown,.html,.htm,text/plain,text/markdown,text/html"
            onChange={readFile}
            className="block w-full text-xs text-muted-foreground file:mr-2 file:rounded-md file:border-0 file:bg-muted file:px-2 file:py-1 file:text-xs file:font-medium file:text-foreground"
          />
          {fileName && <p className="text-xs text-muted-foreground">已读取：{fileName}</p>}
          <textarea
            aria-label="资料内容"
            value={content}
            onChange={(event) => setContent(event.target.value)}
            placeholder="也可以直接粘贴资料内容"
            rows={4}
            className="w-full resize-y rounded-lg border bg-background px-2 py-1.5 text-sm outline-none focus-visible:ring-2 focus-visible:ring-ring"
          />
          <div className="flex items-center justify-between gap-2">
            <p className="text-xs text-muted-foreground">前端传原文，后端生成 Embedding。</p>
            <Button type="submit" size="sm" disabled={submitting}>
              {submitting ? "入库中…" : "建立向量索引"}
            </Button>
          </div>
          {message && <p className="text-xs text-green-700" role="status">{message}</p>}
          {error && <p className="text-xs text-destructive" role="alert">{error}</p>}
        </form>
      </div>
    </details>
  );
}
