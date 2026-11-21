import type { EventStream, ResearchApi, ResearchEvent, ResearchResponse, ResearchSource, ThreadSummary } from "./research-api";

export type ChatMessage = {
  id: string;
  role: "user" | "assistant";
  text: string;
  createdAt: string;
  sources?: ResearchSource[];
  pending?: boolean;
  turnId?: string;
  stopped?: boolean;
};

export type SessionState = {
  threadId: string;
  messages: ChatMessage[];
  status: ResearchResponse | null;
  running: boolean;
  ready: boolean;
  error: string;
  threads: ThreadSummary[];
  threadsNextBeforeId: string | null;
  historyLoading: boolean;
  historyError: string;
  messagesNextBeforeId: string | null;
  messagesLoading: boolean;
  /** 本轮推送来的执行步骤（工具调用、模型调用），只用于显示过程。 */
  events: ResearchEvent[];
  /** 进度推送是否正常；断开时按原间隔轮询。 */
  streaming: boolean;
};

type Run = {
  assistantId: string;
  previousTurnId: string;
  turnId: string;
  stopRequested: boolean;
  stopConfirmed?: boolean;
};
type SavedSession = { version: 1; threadId: string; messages: ChatMessage[]; run: Run | null };
const STORAGE_KEY = "local-research-chat-v1";
const ACTIVE_KEY = "local-research-active-thread";
const busy = (status: ResearchResponse) => ["RUNNING", "STOPPING"].includes(status.resume_status ?? status.execution_status ?? "");
const errorMessage = (error: unknown) => error instanceof Error ? error.message : "无法连接研究服务。";

/** 管理单个不分支的 Java 会话；assistant-ui 负责渲染其中的消息。 */
export class ResearchSession {
  private state: SessionState = {
    threadId: "", messages: [], status: null, running: false, ready: false, error: "",
    threads: [], threadsNextBeforeId: null, historyLoading: false, historyError: "",
    messagesNextBeforeId: null, messagesLoading: false, events: [], streaming: false,
  };
  private listeners = new Set<() => void>();
  private storage?: Storage;
  private preferences?: Storage;
  private run: Run | null = null;
  private timer?: ReturnType<typeof setTimeout>;
  private connected = false;
  private stopInFlight = false;
  // 重连或切换会话时递增编号，防止旧请求覆盖当前会话。
  private connection = 0;
  private lifecycle = 0;
  private preparing = false;
  private cancelSend = false;
  private requestPending = false;
  private historyRefreshPending = false;
  private stream?: { turnId: string; handle?: EventStream };

  constructor(private api: ResearchApi, private pollMs = 1500) {}

  getSnapshot = () => this.state;
  subscribe = (listener: () => void) => {
    this.listeners.add(listener);
    return () => { this.listeners.delete(listener); };
  };

  /** 恢复页面缓存和当前会话选择，再向服务器查询历史与运行状态。 */
  connect(storage?: Storage, preferences?: Storage) {
    this.connected = true;
    this.storage = storage;
    this.preferences = preferences;
    const connection = ++this.connection;
    const lifecycle = ++this.lifecycle;
    if (!this.state.threadId) {
      let saved: SavedSession | undefined;
      try {
        const value = storage?.getItem(STORAGE_KEY);
        if (value) saved = JSON.parse(value);
      } catch { /* 浏览器缓存被禁用或损坏时，在本地创建新会话。 */ }
      if (saved?.version === 1 && typeof saved.threadId === "string" && saved.threadId
          && Array.isArray(saved.messages) && saved.messages.every((message) =>
            typeof message.id === "string" && typeof message.text === "string"
            && ["user", "assistant"].includes(message.role) && !Number.isNaN(Date.parse(message.createdAt)))
          && (!saved.run || (typeof saved.run.turnId === "string" && typeof saved.run.previousTurnId === "string"
            && typeof saved.run.assistantId === "string" && typeof saved.run.stopRequested === "boolean"))) {
        this.run = saved.run ?? null;
        this.update({ threadId: saved.threadId, messages: saved.messages, running: !!this.run });
      } else {
        let active: string | null = null;
        try { active = preferences?.getItem(ACTIVE_KEY) ?? null; } catch { /* 当前会话选择只作为可选的偏好设置保存。 */ }
        this.update({ threadId: active || crypto.randomUUID() });
      }
    }
    void this.refreshThreads();
    if (this.run) void this.check(connection);
    else void this.loadActive(connection);
    return () => {
      if (lifecycle !== this.lifecycle) return;
      this.connected = false;
      clearTimeout(this.timer);
      this.closeStream();
    };
  }

  private update(patch: Partial<SessionState>) {
    this.state = { ...this.state, ...patch };
    try {
      this.storage?.setItem(STORAGE_KEY, JSON.stringify({
        version: 1, threadId: this.state.threadId, messages: this.state.messages, run: this.run,
      } satisfies SavedSession));
    } catch { /* sessionStorage 不可用时，会话继续保存在内存中。 */ }
    try { this.preferences?.setItem(ACTIVE_KEY, this.state.threadId); } catch { /* 历史记录仍保存在 PostgreSQL 中。 */ }
    this.listeners.forEach((listener) => listener());
  }

  private schedule() {
    clearTimeout(this.timer);
    if (this.connected && this.state.running) {
      // 进度推送正常时轮询只作兜底，放慢到 4 倍间隔。
      const delay = this.state.streaming ? this.pollMs * 4 : this.pollMs;
      this.timer = setTimeout(() => { void this.check(this.connection); }, delay);
    }
  }

  /** 只查询服务器状态，不重新发送问题，也不重复调用模型。 */
  private async check(connection: number) {
    const run = this.run;
    const threadId = this.state.threadId;
    try {
      const status = await this.api.status(threadId, run?.turnId);
      if (connection !== this.connection || !this.connected || run !== this.run || threadId !== this.state.threadId) return;
      this.update({ ready: true, error: "" });
      if (run) {
        // ask 追加新的用户事件前，服务器报告的最新轮次可能仍是上一轮。
        if (status.turn_id && status.turn_id !== run.previousTurnId) {
          run.turnId = status.turn_id;
          // 只订阅仍在运行的轮；已结束的轮直接取结果，不再重开推送。
          if (busy(status)) this.openStream(run.turnId);
          if (run.stopRequested && !run.stopConfirmed
              && !["COMPLETED", "STOPPED"].includes(status.resume_status ?? "")) {
            await this.sendStop(run);
          } else {
            this.receive(status, run);
          }
        } else if (!this.requestPending && !busy(status)) {
          // 请求失败时可能尚未到达 Java 后端，用户此时也可能刷新页面。
          this.update({ status });
          this.finish(run, "没有找到已启动的本轮研究，请重新发送问题。");
        }
      } else {
        this.update({ status, running: busy(status) });
      }
    } catch (error) {
      if (connection === this.connection && this.connected && run === this.run && threadId === this.state.threadId) {
        this.update({ ready: true, error: errorMessage(error) });
      }
    }
    this.schedule();
  }

  refresh = async () => {
    if (this.preparing || this.state.messagesLoading) return;
    if (!this.state.ready && !this.run) await this.loadActive(this.connection);
    else await this.check(this.connection);
    void this.refreshThreads();
  };

  /** 读取或追加侧栏会话列表；请求期间收到刷新需求时，结束后补读一次。 */
  refreshThreads = async (more = false) => {
    if (this.state.historyLoading) {
      if (!more) this.historyRefreshPending = true;
      return;
    }
    const before = more ? this.state.threadsNextBeforeId : undefined;
    if (more && !before) return;
    this.update({ historyLoading: true, historyError: "" });
    try {
      const page = await this.api.threads(before ?? undefined);
      const items = more ? [...this.state.threads, ...page.items] : page.items;
      this.update({ threads: [...new Map(items.map((item) => [item.threadId, item])).values()], threadsNextBeforeId: page.nextBeforeId });
    } catch (error) {
      this.update({ historyError: errorMessage(error) });
    } finally {
      this.update({ historyLoading: false });
      const pending = this.historyRefreshPending;
      this.historyRefreshPending = false;
      if (pending && this.connected) void this.refreshThreads();
    }
  };

  /** 从数据库读取原始消息，并依据服务器状态恢复界面，不自动重发问题。 */
  private async loadActive(connection: number) {
    const threadId = this.state.threadId;
    this.update({ ready: false, messagesLoading: true, error: "" });
    try {
      const [page, status] = await Promise.all([this.api.messages(threadId), this.api.status(threadId)]);
      if (connection !== this.connection || !this.connected || threadId !== this.state.threadId) return;
      const messages: ChatMessage[] = [...page.items];
      const user = messages.findLast((message) => message.role === "user" && message.turnId === status.turn_id);
      let assistant = messages.findLast((message) => message.role === "assistant" && message.turnId === status.turn_id);
      if (user && !assistant) {
        const result = status.result ?? status;
        const text = busy(status) ? "" : status.resume_status === "STOPPED" ? "本轮研究已停止，可以发送新问题。"
          : result.answer || status.resume_error || result.execution_error || "本轮未完成，可查询状态或继续研究。";
        assistant = { id: `turn-${status.turn_id}`, turnId: status.turn_id, role: "assistant", text,
          createdAt: user.createdAt, pending: busy(status), stopped: status.resume_status === "STOPPED", sources: result.answer_sources };
        messages.push(assistant);
      }
      if (busy(status)) {
        this.run = { assistantId: assistant?.id ?? "", previousTurnId: "", turnId: status.turn_id,
          stopRequested: status.resume_status === "STOPPING", stopConfirmed: status.resume_status === "STOPPING" };
        this.openStream(status.turn_id);
      }
      this.update({ messages, status, running: busy(status), ready: true, messagesLoading: false, messagesNextBeforeId: page.nextBeforeId });
      this.schedule();
    } catch (error) {
      if (connection === this.connection && this.connected && threadId === this.state.threadId) {
        this.update({ messagesLoading: false, error: errorMessage(error) });
      }
    }
  }

  selectChat = async (threadId: string) => {
    if (this.state.running || this.preparing || threadId === this.state.threadId) return;
    this.run = null;
    this.requestPending = false;
    clearTimeout(this.timer);
    this.closeStream();
    const connection = ++this.connection;
    this.update({ threadId, messages: [], status: null, running: false, ready: false, error: "", messagesNextBeforeId: null, events: [] });
    await this.loadActive(connection);
  };

  loadOlder = async () => {
    const before = this.state.messagesNextBeforeId;
    if (!before || this.state.messagesLoading || this.state.running) return;
    const connection = this.connection;
    const threadId = this.state.threadId;
    this.update({ messagesLoading: true });
    try {
      const page = await this.api.messages(threadId, before);
      if (connection !== this.connection || threadId !== this.state.threadId || !this.connected) return;
      const seen = new Set(this.state.messages.map((message) => message.id));
      this.update({ messages: [...page.items.filter((message) => !seen.has(message.id)), ...this.state.messages], messagesNextBeforeId: page.nextBeforeId, messagesLoading: false });
    } catch (error) {
      if (connection === this.connection && this.connected) this.update({ messagesLoading: false, error: errorMessage(error) });
    }
  };

  ask = async (question: string) => {
    if (!question.trim() || this.state.running || !this.state.ready || this.state.messagesLoading) return;
    this.preparing = true;
    this.cancelSend = false;
    this.update({ running: true, status: null, error: "" });
    // 发送新问题前先确认上一轮状态，避免覆盖尚未结束的研究。
    let previous: ResearchResponse;
    try {
      previous = await this.api.status(this.state.threadId);
    } catch (error) {
      this.preparing = false;
      this.update({ running: false, error: errorMessage(error) });
      return;
    }
    this.preparing = false;
    if (this.cancelSend) {
      this.update({ running: false, status: previous, error: "已取消发送问题。" });
      return;
    }
    if (busy(previous) || previous.can_resume) {
      this.update({ status: previous, running: busy(previous), error: "上一轮尚未结束，请先停止或继续该轮。" });
      this.schedule();
      return;
    }
    // 先显示用户消息和空的回答占位；研究完成后填回同一条助手消息。
    const assistantId = crypto.randomUUID();
    const run: Run = { assistantId, previousTurnId: previous.turn_id, turnId: "", stopRequested: false };
    this.closeStream();
    this.run = run;
    this.requestPending = true;
    this.update({
      status: null,
      events: [],
      messages: [...this.state.messages,
        { id: crypto.randomUUID(), role: "user", text: question.trim(), createdAt: new Date().toISOString() },
        { id: assistantId, role: "assistant", text: "", pending: true, createdAt: new Date().toISOString() }],
    });
    this.schedule();
    await this.execute(() => this.api.ask(this.state.threadId, question.trim()), run);
  };

  /** 沿用原轮次继续研究，并更新原助手消息。 */
  resume = async () => {
    if (this.state.running || this.state.messagesLoading || !this.state.ready || !this.state.status?.can_resume || !this.state.status.turn_id) return;
    const turnId = this.state.status.turn_id;
    const last = this.state.messages.at(-1);
    const assistantId = last?.role === "assistant" ? last.id : crypto.randomUUID();
    const run: Run = { assistantId, previousTurnId: "", turnId, stopRequested: false };
    this.closeStream();
    this.run = run;
    const messages = last?.id === assistantId
      ? this.state.messages.map((message) => message.id === assistantId ? { ...message, text: "", pending: true } : message)
      : [...this.state.messages, { id: assistantId, role: "assistant" as const, text: "", pending: true, createdAt: new Date().toISOString() }];
    this.update({ messages, running: true, error: "", events: [], status: { ...this.state.status, resume_status: "RUNNING", can_resume: false } });
    this.openStream(turnId);
    this.schedule();
    await this.execute(() => this.api.resume(this.state.threadId, turnId), run);
  };

  private async execute(request: () => Promise<ResearchResponse>, run: Run) {
    this.requestPending = true;
    try {
      const result = await request();
      if (this.run !== run) return;
      if (result.turn_id) run.turnId = result.turn_id;
      if (run.stopRequested && !run.stopConfirmed && run.turnId
          && !["COMPLETED", "STOPPED"].includes(result.resume_status ?? "")
          && !result.answer) {
        // 首次轮询前，请求失败也可能已经留下可恢复的保存点。
        // 此时应执行用户的停止请求，而不是提示继续该轮。
        await this.sendStop(run);
        return;
      }
      // 调用失败仍可能留下可恢复的保存点；ask 响应不包含 can_resume。
      if (result.execution_status === "FAILED") {
        try {
          const status = await this.api.status(this.state.threadId, run.turnId);
          this.receive({ ...result, ...status, execution_error: result.execution_error }, run);
        } catch { this.receive(result, run); }
      } else {
        this.receive(result, run);
      }
    } catch (error) {
      if (this.run === run) {
        // HTTP 连接丢失不代表 Java 后端已经停止执行。
        this.update({ error: `${errorMessage(error)} 正在查询本轮状态，请勿重复发送。` });
      }
    } finally {
      if (this.run === run) this.requestPending = false;
    }
    this.schedule();
  }

  private receive(response: ResearchResponse, run: Run) {
    if (this.run !== run) return;
    const result = response.result ?? response;
    const status = response.resume_status ?? result.execution_status ?? "";
    this.update({ status: response });
    if (busy(response)) return;
    if (status === "COMPLETED" || (result.answer && result.execution_status !== "FAILED")) {
      this.finish(run, result.answer || "本轮已完成，没有返回回答。", result.answer_sources);
    } else if (status === "STOPPED") {
      this.finish(run, "本轮研究已停止，可以发送新问题。");
    } else {
      this.finish(run, result.execution_error || response.resume_error || "本轮未完成，可查询状态或继续研究。");
    }
  }

  /** 将最终结果填回占位消息，并刷新历史侧栏。 */
  private finish(run: Run, text: string, sources?: ResearchSource[]) {
    if (this.run !== run) return;
    this.run = null;
    clearTimeout(this.timer);
    this.update({
      running: false,
      error: "",
      messages: this.state.messages.map((message) => message.id === run.assistantId ? { ...message, text, sources, turnId: run.turnId, pending: false } : message),
    });
    void this.refreshThreads();
  }

  /** 请求终止当前轮，继续轮询直到服务器确认本轮结束。 */
  stop = async () => {
    if (!this.state.running && !this.state.status?.can_resume) return;
    if (this.preparing) { this.cancelSend = true; return; }
    // 从缓存恢复或其他标签页启动的执行，可能只知道服务器当前的轮次编号。
    if (!this.run && this.state.status?.turn_id) {
      const last = this.state.messages.at(-1);
      const run: Run = { assistantId: last?.role === "assistant" ? last.id : "", previousTurnId: "", turnId: this.state.status.turn_id, stopRequested: true };
      this.run = run;
    }
    if (!this.run) return;
    this.run.stopRequested = true;
    this.update({ running: true, status: { thread_id: this.state.threadId, turn_id: this.run.turnId, resume_status: "STOPPING" } });
    if (this.run.turnId) await this.sendStop(this.run);
    this.schedule();
  };

  private async sendStop(run: Run) {
    if (this.stopInFlight || run.stopConfirmed || this.run !== run) return;
    this.stopInFlight = true;
    try {
      const result = await this.api.stop(this.state.threadId, run.turnId);
      run.stopConfirmed = ["STOPPING", "STOPPED", "COMPLETED"].includes(result.resume_status ?? result.execution_status ?? "");
      this.receive(result, run);
    } catch (error) {
      if (this.run === run) this.update({ error: `停止请求未确认：${errorMessage(error)} 将继续重试。` });
    } finally {
      this.stopInFlight = false;
    }
  }

  /**
   * 订阅本轮进度推送，同一轮只开一路。推送只用于显示执行过程；
   * 是否结束、最终回答仍以状态查询为准，推送断开时轮询照常进行。
   */
  private openStream(turnId: string) {
    if (!this.api.events || !turnId || !this.connected || this.stream?.turnId === turnId) return;
    this.closeStream();
    const threadId = this.state.threadId;
    const stream: { turnId: string; handle?: EventStream } = { turnId };
    const current = () => this.stream === stream && threadId === this.state.threadId;
    this.stream = stream;
    stream.handle = this.api.events(threadId, turnId, {
      onEvent: (event) => {
        if (!current()) return;
        // 重连时后端从 Last-Event-ID 之后继续；这里再按编号去重一次。
        const last = this.state.events.at(-1);
        if (last && event.id <= last.id) return;
        this.update({ events: [...this.state.events, event], streaming: true });
      },
      onProgress: (progress) => {
        if (!current()) return;
        this.update({ streaming: true, status: { ...this.state.status, ...progress } });
      },
      onEnd: () => {
        if (!current()) return;
        this.closeStream();
        // 推送说明本轮已结束：立即查询一次状态取回结果，不等下一次轮询。
        if (this.run) void this.check(this.connection);
      },
      onError: () => { if (current() && this.state.streaming) this.update({ streaming: false }); },
    });
  }

  private closeStream() {
    const stream = this.stream;
    this.stream = undefined;
    stream?.handle?.close();
    if (this.state.streaming) this.update({ streaming: false });
  }
  /** 创建新的会话编号；旧会话仍保存在数据库中，可从侧栏重新打开。 */
  newChat = () => {
    if (this.state.running || this.preparing) return;
    this.run = null;
    this.requestPending = false;
    ++this.connection;
    clearTimeout(this.timer);
    this.closeStream();
    this.update({ threadId: crypto.randomUUID(), messages: [], status: null, error: "", ready: true, messagesLoading: false, messagesNextBeforeId: null, events: [] });
    void this.refreshThreads();
  };
}
