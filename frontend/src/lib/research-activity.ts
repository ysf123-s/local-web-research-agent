import type { ResearchEvent } from "./research-api";

export type ActivityRow = {
  id: string;
  kind: "search" | "page" | "local" | "skill" | "model" | "tool";
  title: string;
  detail: string;
  state: "running" | "ok" | "failed";
  taskId?: string;
};

export type ActivitySummary = { models: number; searches: number; pages: number; skills: number; failures: number };

const stageNames: Record<string, string> = {
  EntryNode: "判断问题类型", ResearchPlanNode: "拆分研究任务", TaskAgentLoop: "子任务决定下一步",
  ResearchTaskEvidenceEvaluator: "验收子任务证据", ResearchTaskQueryBuilder: "生成检索词",
  EvidenceGateNode: "核对证据", FinalAnswerNode: "撰写回答", "WorkingContext.compact": "压缩历史对话",
};

const nodeNames: Record<string, string> = {
  entry: "判断问题类型", research_plan: "拆分研究任务", research_tasks: "执行研究任务",
  local_retrieval: "检索本地资料", web_research: "检索网页", web_source_check: "读取网页正文",
  evidence_gate: "核对证据", final_answer: "撰写回答", __END__: "已结束",
};

/** 状态里的 next_node 是下一个要执行的节点，即当前所处的阶段。 */
export const stageLabel = (node?: string) => (node && nodeNames[node]) || "";

const toolKinds: Record<string, ActivityRow["kind"]> = {
  ai_web_search: "search", search_web: "search", web_source_check: "page", read_page: "page",
  local_hybrid_retrieval: "local", search_local: "local", read_skill: "skill",
};

const shortUrl = (value?: string) => {
  if (!value) return "";
  try {
    const url = new URL(value);
    const path = url.pathname.length > 40 ? `${url.pathname.slice(0, 40)}…` : url.pathname;
    return `${url.hostname}${path === "/" ? "" : path}`;
  } catch {
    return value;
  }
};

const seconds = (millis?: number) => typeof millis === "number" ? `${(millis / 1000).toFixed(1)} 秒` : "";

function callRow(event: ResearchEvent): ActivityRow {
  const kind = toolKinds[event.tool ?? ""] ?? "tool";
  const title = kind === "search" ? `搜索：${event.query ?? ""}`
    : kind === "page" ? `读取网页：${shortUrl(event.url)}`
    : kind === "local" ? `检索本地资料：${event.query ?? ""}`
    : kind === "skill" ? `加载研究技巧：${event.name ?? ""}`
    : `调用工具：${event.tool ?? "未知"}`;
  return { id: `tool-${event.id}`, kind, title, detail: "进行中", state: "running", taskId: event.taskId };
}

function resultDetail(event: ResearchEvent): string {
  if (event.kind === "search") {
    const via = event.provider ? `（${event.provider}${event.fallbackReason ? "，已切换备用" : ""}）` : "";
    return `${event.count ?? 0} 条结果${via}`;
  }
  if (event.kind === "page") {
    return event.success ? `已读取${event.fetchedBy ? `（${event.fetchedBy}）` : ""}` : `失败：${event.fetchError ?? event.fetchStatus ?? "未知原因"}`;
  }
  if (event.kind === "local") return `${event.count ?? 0} 段${event.channelErrors ? "，部分检索通道失败" : ""}`;
  if (event.kind === "skill") return `已加载（${event.chars ?? 0} 字）`;
  if (event.kind === "error") return `失败：${event.error ?? "未知原因"}`;
  return event.success ? "完成" : "失败";
}

/** 把事件按 callId 合并成"调用 + 结果"的一行；没有结果的调用显示为进行中。 */
export function activityRows(events: ResearchEvent[]): ActivityRow[] {
  const rows: ActivityRow[] = [];
  const calls = new Map<string, ActivityRow>();
  for (const event of events) {
    if (event.type === "TOOL_CALL" || event.type === "LLM_CALL") {
      const row = event.type === "TOOL_CALL" ? callRow(event) : {
        id: `llm-${event.id}`, kind: "model" as const, detail: "进行中", state: "running" as const,
        title: `模型：${stageNames[event.stage ?? ""] ?? event.stage ?? "调用"}${(event.attempt ?? 1) > 1 ? `（第 ${event.attempt} 次）` : ""}`,
      };
      rows.push(row);
      if (event.callId) calls.set(event.callId, row);
    } else if (event.type === "TOOL_RESULT" || event.type === "LLM_RESULT") {
      const row = event.callId ? calls.get(event.callId) : undefined;
      if (!row) continue;
      if (event.type === "TOOL_RESULT") {
        row.state = event.success && event.kind !== "error" ? "ok" : "failed";
        row.detail = resultDetail(event);
      } else {
        row.state = event.outcome === "OK" ? "ok" : "failed";
        row.detail = event.outcome === "OK" ? seconds(event.durationMillis)
          : `失败：${event.error ?? event.outcome ?? "未知原因"}`;
      }
    }
  }
  return rows;
}

export function activitySummary(rows: ActivityRow[]): ActivitySummary {
  const count = (kind: ActivityRow["kind"]) => rows.filter((row) => row.kind === kind).length;
  return {
    models: count("model"), searches: count("search") + count("local"), pages: count("page"),
    skills: count("skill"), failures: rows.filter((row) => row.state === "failed").length,
  };
}