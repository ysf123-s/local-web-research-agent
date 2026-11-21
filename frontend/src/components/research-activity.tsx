"use client";

import { useEffect, useRef } from "react";
import {
  BookOpenIcon, BotIcon, CircleAlertIcon, CircleCheckIcon, DatabaseIcon, FileTextIcon,
  LoaderCircleIcon, SearchIcon, WrenchIcon,
} from "lucide-react";
import type { ResearchEvent, ResearchResponse } from "@/lib/research-api";
import { activityRows, activitySummary, stageLabel, type ActivityRow } from "@/lib/research-activity";

const kindIcons = {
  search: SearchIcon, page: FileTextIcon, local: DatabaseIcon, skill: BookOpenIcon, model: BotIcon, tool: WrenchIcon,
} as const;

/** 本轮执行过程：当前阶段、各类调用次数和逐条步骤；研究进行中展开，结束后折叠。 */
export function ResearchActivity({ events, status, running, streaming }: {
  events: ResearchEvent[]; status: ResearchResponse | null; running: boolean; streaming: boolean;
}) {
  const rows = activityRows(events);
  const list = useRef<HTMLOListElement>(null);
  useEffect(() => {
    if (running && list.current) list.current.scrollTop = list.current.scrollHeight;
  }, [rows.length, running]);
  if (!rows.length) return null;
  const summary = activitySummary(rows);
  const stage = running ? stageLabel(status?.next_node) : "";
  const header = (
    <div className="flex flex-wrap items-center gap-x-3 gap-y-1 text-xs text-muted-foreground">
      {stage && <span className="font-medium text-foreground">当前阶段：{stage}</span>}
      <span>模型 {summary.models} 次</span>
      <span>检索 {summary.searches} 次</span>
      <span>读页 {summary.pages} 次</span>
      {summary.skills > 0 && <span>研究技巧 {summary.skills} 次</span>}
      {summary.failures > 0 && <span className="text-destructive">失败 {summary.failures} 次</span>}
      {running && !streaming && <span>实时推送已断开，正在按轮询更新</span>}
    </div>
  );
  const steps = (
    <ol ref={list} aria-label="执行步骤" className="mt-2 max-h-44 space-y-1 overflow-y-auto pr-1 text-xs">
      {rows.map((row) => <Step key={row.id} row={row} />)}
    </ol>
  );
  if (running) return <div>{header}{steps}</div>;
  return (
    <details>
      <summary className="cursor-pointer text-xs text-muted-foreground">执行过程（{rows.length} 步）</summary>
      <div className="mt-2">{header}{steps}</div>
    </details>
  );
}

function Step({ row }: { row: ActivityRow }) {
  const Icon = kindIcons[row.kind];
  const State = row.state === "running" ? LoaderCircleIcon : row.state === "ok" ? CircleCheckIcon : CircleAlertIcon;
  const stateLabel = row.state === "running" ? "进行中" : row.state === "ok" ? "成功" : "失败";
  return (
    <li className="flex items-start gap-2">
      <Icon aria-hidden className="mt-0.5 size-3.5 shrink-0 text-muted-foreground" />
      <span className="min-w-0 flex-1 truncate" title={row.title}>
        {row.taskId && <span className="mr-1 rounded bg-muted px-1 text-muted-foreground">{row.taskId}</span>}
        {row.title}
      </span>
      <span title={row.detail} className={`max-w-[45%] shrink-0 truncate ${row.state === "failed" ? "text-destructive" : "text-muted-foreground"}`}>{row.detail}</span>
      <State aria-label={stateLabel} className={`mt-0.5 size-3.5 shrink-0 ${row.state === "running" ? "animate-spin text-muted-foreground"
        : row.state === "ok" ? "text-emerald-600" : "text-destructive"}`} />
    </li>
  );
}