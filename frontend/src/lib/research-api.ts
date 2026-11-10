export type ResearchSource = { id: string; kind: string; title: string; url: string };

export type ResearchResponse = {
  thread_id: string;
  turn_id: string;
  answer?: string;
  answer_sources?: ResearchSource[];
  execution_status?: string;
  execution_error?: string;
  resume_status?: string;
  resume_error?: string;
  can_resume?: boolean;
  next_node?: string;
  tool_call_count?: number;
  task_progress?: { phase: string; saved_task_ids: string[] }[];
  result?: ResearchResponse;
};

export type VectorIndexResponse = {
  sourceId: string;
  chunkCount: number;
};

export type ThreadSummary = {
  threadId: string;
  title: string;
  updatedAt: string;
  messageCount: number;
  lastMessageId: string;
};
export type HistoryMessage = {
  id: string;
  turnId: string;
  role: "user" | "assistant";
  text: string;
  createdAt: string;
  sources: ResearchSource[];
  stopped: boolean;
};
export type ThreadPage = { items: ThreadSummary[]; nextBeforeId: string | null };
export type MessagePage = { threadId: string; items: HistoryMessage[]; nextBeforeId: string | null };

/** 前端使用的后端接口约定，统一管理提问、状态、停止、恢复和历史查询。 */
export interface ResearchApi {
  ask(threadId: string, question: string): Promise<ResearchResponse>;
  status(threadId: string, turnId?: string): Promise<ResearchResponse>;
  stop(threadId: string, turnId: string): Promise<ResearchResponse>;
  resume(threadId: string, turnId: string): Promise<ResearchResponse>;
  threads(beforeId?: string): Promise<ThreadPage>;
  messages(threadId: string, beforeId?: string): Promise<MessagePage>;
}

async function request(
  action: string,
  params: Record<string, string>,
  method: "GET" | "POST" = "GET",
): Promise<ResearchResponse> {
  // 请求先到 Next.js 的同源代理，再转发给 Java 后端。
  const response = await fetch(`/api/research/${action}?${new URLSearchParams(params)}`, {
    method,
    cache: "no-store",
    signal: action === "status" || action === "stop" ? AbortSignal.timeout(10_000) : undefined,
  });
  if (!response.ok) throw new Error(`研究服务请求失败（HTTP ${response.status}），请确认后端已启动。`);
  const data: ResearchResponse = await response.json();
  if (typeof data.thread_id !== "string" || typeof data.turn_id !== "string") {
    throw new Error("研究服务返回了无法识别的响应。");
  }
  return data;
}

export const researchApi: ResearchApi = {
  ask: (threadId, question) => request("ask", { threadId, question }),
  status: (threadId, turnId = "") => request("status", { threadId, turnId }),
  stop: (threadId, turnId) => request("stop", { threadId, turnId }, "POST"),
  resume: (threadId, turnId) => request("resume", { threadId, turnId }, "POST"),
  threads: (beforeId) => historyRequest("threads", beforeId ? { beforeId } : {}),
  messages: (threadId, beforeId) => historyRequest("messages", { threadId, ...(beforeId ? { beforeId } : {}) }),
};

function historyRequest(action: "threads", params: Record<string, string>): Promise<ThreadPage>;
function historyRequest(action: "messages", params: Record<string, string>): Promise<MessagePage>;
async function historyRequest(action: "threads" | "messages", params: Record<string, string>): Promise<ThreadPage | MessagePage> {
  const response = await fetch(`/api/research/${action}?${new URLSearchParams(params)}`, {
    cache: "no-store", signal: AbortSignal.timeout(10_000),
  });
  // 尚未发送问题的新会话，在数据库中还没有事件记录。
  if (action === "messages" && response.status === 404) {
    return { threadId: params.threadId, items: [], nextBeforeId: null };
  }
  if (!response.ok) throw new Error(`读取会话历史失败（HTTP ${response.status}）。请确认后端已更新并启动。`);
  const data = await response.json();
  if (!data || !Array.isArray(data.items)
    || !(data.nextBeforeId === null || typeof data.nextBeforeId === "string")
    || (action === "messages" && data.threadId !== params.threadId)) {
    throw new Error("会话历史接口返回了无法识别的响应。");
  }
  return data;
}

/** 以纯文本上传资料原文，分片和向量化由后端完成。 */
export async function indexSource(
  sourceId: string,
  sourceType: string,
  content: string,
): Promise<VectorIndexResponse> {
  const params = new URLSearchParams({ sourceId, sourceType });
  const response = await fetch(`/api/research/sources?${params}`, {
    method: "POST",
    headers: { "content-type": "text/plain; charset=utf-8" },
    body: content,
    cache: "no-store",
  });
  if (!response.ok) {
    throw new Error(`资料入库失败（HTTP ${response.status}），请确认后端已启动。`);
  }
  const data: unknown = await response.json();
  if (!data || typeof data !== "object"
    || typeof (data as VectorIndexResponse).sourceId !== "string"
    || typeof (data as VectorIndexResponse).chunkCount !== "number") {
    throw new Error("资料入库接口返回了无法识别的响应。");
  }
  return data as VectorIndexResponse;
}

/** 仅允许 HTTP(S) 来源链接；无效地址返回 undefined。 */
export function safeSourceUrl(value: string): string | undefined {
  try {
    const url = new URL(value);
    return url.protocol === "https:" || url.protocol === "http:" ? url.href : undefined;
  } catch {
    return undefined;
  }
}
