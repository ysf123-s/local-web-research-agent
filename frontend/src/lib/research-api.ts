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

/** 后端推送的一条事件摘要（/research/events 的 event 消息），只含步骤、参数和结果摘要。 */
export type ResearchEvent = {
  id: number;
  type: "USER_MESSAGE" | "ASSISTANT_MESSAGE" | "TOOL_CALL" | "TOOL_RESULT" | "LLM_CALL" | "LLM_RESULT" | "COMPACTION";
  callId?: string;
  at?: string;
  tool?: string;
  taskId?: string;
  query?: string;
  url?: string;
  name?: string;
  mode?: string;
  success?: boolean;
  kind?: "search" | "page" | "local" | "skill" | "error" | "other";
  provider?: string;
  count?: number;
  fallbackReason?: string;
  sources?: { title?: string; url?: string }[];
  titles?: string[];
  fetchStatus?: string;
  fetchedBy?: string;
  fetchError?: string;
  channelErrors?: string;
  chars?: number;
  error?: string;
  stage?: string;
  attempt?: number;
  outcome?: string;
  durationMillis?: number;
  promptTokens?: number;
  completionTokens?: number;
  node?: string;
};

export type EventHandlers = {
  onEvent: (event: ResearchEvent) => void;
  onProgress: (progress: ResearchResponse) => void;
  onEnd: (progress: ResearchResponse) => void;
  onError: () => void;
};
export type EventStream = { close: () => void };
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
  /** 订阅一轮的进度推送；不提供时只靠状态轮询。 */
  events?(threadId: string, turnId: string, handlers: EventHandlers): EventStream;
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
  events: (threadId, turnId, handlers) => openEvents(threadId, turnId, handlers),
};

/**
 * 用浏览器 EventSource 订阅进度。断线时浏览器自动重连并带上 Last-Event-ID，后端从断点继续推送；
 * 收到 end 后主动关闭，避免浏览器把正常结束当成断线反复重连。
 */
function openEvents(threadId: string, turnId: string, handlers: EventHandlers): EventStream {
  if (typeof EventSource === "undefined") {
    handlers.onError();
    return { close: () => {} };
  }
  const source = new EventSource(`/api/research/events?${new URLSearchParams({ threadId, turnId })}`);
  const parse = (message: MessageEvent): unknown => {
    try { return JSON.parse(message.data); } catch { return null; }
  };
  source.addEventListener("event", (message) => {
    const data = parse(message) as ResearchEvent | null;
    if (data && typeof data.id === "number" && typeof data.type === "string") handlers.onEvent(data);
  });
  source.addEventListener("progress", (message) => {
    const data = parse(message) as ResearchResponse | null;
    if (data && typeof data.turn_id === "string") handlers.onProgress(data);
  });
  source.addEventListener("end", (message) => {
    source.close();
    handlers.onEnd((parse(message) as ResearchResponse | null) ?? { thread_id: threadId, turn_id: turnId });
  });
  source.onerror = () => handlers.onError();
  return { close: () => source.close() };
}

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
