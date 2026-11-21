import assert from "node:assert/strict";
import { test } from "node:test";
import type { EventHandlers, ResearchApi, ResearchResponse } from "./research-api";
import { safeSourceUrl } from "./research-api";
import { ResearchSession } from "./research-session";

function deferred<T>() {
  let resolve!: (value: T) => void;
  let reject!: (error: Error) => void;
  const promise = new Promise<T>((yes, no) => { resolve = yes; reject = no; });
  return { promise, resolve, reject };
}
const tick = () => new Promise<void>((resolve) => setImmediate(resolve));
const response = (turn: string, status: string, extra: Partial<ResearchResponse> = {}): ResearchResponse => ({
  thread_id: "test", turn_id: turn, resume_status: status, ...extra,
});

function setup() {
  let current = response("old", "COMPLETED");
  const ask = deferred<ResearchResponse>();
  const resume = deferred<ResearchResponse>();
  const stops: string[] = [];
  const questions: string[] = [];
  const resumed: string[] = [];
  const api: ResearchApi = {
    threads: async () => ({ items: [], nextBeforeId: null }),
    messages: async (threadId) => ({ threadId, items: [], nextBeforeId: null }),
    status: async () => current,
    ask: async (_thread, question) => { questions.push(question); return ask.promise; },
    resume: async (_thread, turn) => { resumed.push(turn); return resume.promise; },
    stop: async (_thread, turn) => { stops.push(turn); return response(turn, "STOPPING"); },
  };
  const session = new ResearchSession(api, 1_000_000);
  return { session, api, ask, resume, stops, questions, resumed, setStatus: (status: ResearchResponse) => { current = status; } };
}

test("立即停止时等待新轮编号，不能停止旧轮；STOPPING 期间不能发送新问题", async (t) => {
  const h = setup(); t.after(h.session.connect()); await tick();
  const sent = h.session.ask("新问题"); await tick();
  await h.session.stop();
  await h.session.refresh();
  assert.deepEqual(h.stops, []);
  assert.equal(h.session.getSnapshot().running, true);
  h.setStatus(response("new", "RUNNING"));
  await h.session.refresh(); await tick();
  assert.deepEqual(h.stops, ["new"]);
  await h.session.ask("不应发送");
  assert.deepEqual(h.questions, ["新问题"]);
  h.setStatus(response("new", "STOPPED")); await h.session.refresh();
  assert.equal(h.session.getSnapshot().running, false);
  assert.match(h.session.getSnapshot().messages[1].text, /已停止/);
  h.ask.resolve(response("new", "STOPPED")); await sent;
});

test("提问结果映射回答和来源，不把 PARTIAL 当作失败", async (t) => {
  const h = setup(); t.after(h.session.connect()); await tick();
  const sent = h.session.ask("问题"); await tick();
  const sources = [{ id: "W1", kind: "WEB", title: "文档", url: "https://example.com" }];
  h.ask.resolve({ thread_id: "test", turn_id: "new", execution_status: "PARTIAL", answer: "有依据的部分", answer_sources: sources });
  await sent;
  assert.equal(h.session.getSnapshot().messages.length, 2);
  assert.equal(h.session.getSnapshot().messages[1].text, "有依据的部分");
  assert.deepEqual(h.session.getSnapshot().messages[1].sources, sources);
  assert.equal(h.session.getSnapshot().running, false);
});

test("轮询先完成、旧 ask 随后返回时，不覆盖新会话或重复回答", async (t) => {
  const h = setup(); t.after(h.session.connect()); await tick();
  const sent = h.session.ask("问题"); await tick();
  h.setStatus(response("new", "COMPLETED", { result: { thread_id: "test", turn_id: "new", answer: "已完成" } }));
  await h.session.refresh();
  assert.equal(h.session.getSnapshot().messages[1].text, "已完成");
  h.session.newChat();
  h.ask.resolve(response("new", "COMPLETED", { answer: "迟到的旧答案" })); await sent;
  assert.deepEqual(h.session.getSnapshot().messages, []);
});

test("HTTP 断开不等于停止，状态完成后恢复结果且不重发问题", async (t) => {
  const h = setup(); t.after(h.session.connect()); await tick();
  const sent = h.session.ask("问题"); await tick();
  h.ask.reject(new Error("连接断开")); await sent;
  assert.equal(h.session.getSnapshot().running, true);
  h.setStatus(response("new", "RUNNING")); await h.session.refresh();
  h.setStatus(response("new", "COMPLETED", { result: { thread_id: "test", turn_id: "new", answer: "服务器结果" } }));
  await h.session.refresh();
  assert.equal(h.session.getSnapshot().messages[1].text, "服务器结果");
  assert.deepEqual(h.questions, ["问题"]);
});

test("失败轮可恢复，继续时保留原用户消息并更新原回答", async (t) => {
  const h = setup(); t.after(h.session.connect()); await tick();
  const sent = h.session.ask("问题"); await tick();
  h.setStatus(response("new", "RESUMABLE", { can_resume: true }));
  h.ask.resolve({ thread_id: "test", turn_id: "new", execution_status: "FAILED", execution_error: "暂时失败" }); await sent;
  assert.equal(h.session.getSnapshot().status?.can_resume, true);
  const resumed = h.session.resume(); await tick();
  h.resume.resolve({ thread_id: "test", turn_id: "new", execution_status: "SUCCESS", answer: "恢复成功" }); await resumed;
  assert.deepEqual(h.resumed, ["new"]);
  assert.equal(h.session.getSnapshot().messages.length, 2);
  assert.equal(h.session.getSnapshot().messages[1].text, "恢复成功");
  assert.deepEqual(h.questions, ["问题"]);
});

test("刷新标签页从本地缓存恢复会话并查询结果，不重发 ask", async (t) => {
  const values = new Map<string, string>();
  const storage: Storage = {
    getItem: (key) => values.get(key) ?? null,
    setItem: (key, value) => { values.set(key, value); },
    removeItem: (key) => { values.delete(key); },
    clear: () => values.clear(), key: (index) => [...values.keys()][index] ?? null,
    get length() { return values.size; },
  };
  const h = setup(); const disconnect = h.session.connect(storage); t.after(disconnect); await tick();
  const sent = h.session.ask("问题"); await tick(); disconnect();
  h.setStatus(response("new", "COMPLETED", { result: { thread_id: "test", turn_id: "new", answer: "刷新后结果" } }));
  const restored = new ResearchSession(h.api, 1_000_000); t.after(restored.connect(storage)); await tick();
  assert.equal(restored.getSnapshot().threadId, h.session.getSnapshot().threadId);
  assert.equal(restored.getSnapshot().messages[1].text, "刷新后结果");
  assert.deepEqual(h.questions, ["问题"]);
  h.ask.resolve(response("new", "COMPLETED", { answer: "刷新后结果" })); await sent;
});

test("检查上一轮期间取消发送，不调用 ask 或 stop", async (t) => {
  const h = setup(); t.after(h.session.connect()); await tick();
  const preflight = deferred<ResearchResponse>(); h.api.status = () => preflight.promise;
  const sent = h.session.ask("问题"); await h.session.stop();
  preflight.resolve(response("old", "COMPLETED")); await sent;
  assert.deepEqual(h.questions, []); assert.deepEqual(h.stops, []);
  assert.equal(h.session.getSnapshot().running, false);
});

test("可以终止已有保存点的中断轮，然后发送新问题", async (t) => {
  const h = setup(); h.setStatus(response("new", "RESUMABLE", { can_resume: true }));
  h.api.stop = async (_thread, turn) => { h.stops.push(turn); return response(turn, "STOPPED", { can_resume: false }); };
  t.after(h.session.connect()); await tick();
  await h.session.stop();
  assert.deepEqual(h.stops, ["new"]);
  assert.equal(h.session.getSnapshot().status?.can_resume, false);
  assert.equal(h.session.getSnapshot().running, false);
});

test("切换新会话后，旧状态请求不能污染新会话", async (t) => {
  const h = setup(); t.after(h.session.connect()); await tick();
  const stale = deferred<ResearchResponse>(); h.api.status = () => stale.promise;
  const refresh = h.session.refresh(); h.session.newChat();
  stale.resolve(response("old", "RESUMABLE", { can_resume: true })); await refresh;
  assert.equal(h.session.getSnapshot().status, null);
});

test("来源链接仅允许 HTTP/HTTPS", () => {
  assert.equal(safeSourceUrl("javascript:alert(1)"), undefined);
  assert.equal(safeSourceUrl("file:///C:/secret"), undefined);
  assert.equal(safeSourceUrl("https://example.com/docs"), "https://example.com/docs");
});

test("立即停止后 ask 先失败，也要终止留下的保存点", async (t) => {
  const h = setup(); t.after(h.session.connect()); await tick();
  h.api.stop = async (_thread, turn) => { h.stops.push(turn); return response(turn, "STOPPED", { can_resume: false }); };
  const sent = h.session.ask("问题"); await tick();
  await h.session.stop();
  h.setStatus(response("new", "RESUMABLE", { can_resume: true }));
  h.ask.resolve({ thread_id: "test", turn_id: "new", execution_status: "FAILED", execution_error: "模拟失败" });
  await sent;
  assert.deepEqual(h.stops, ["new"]);
  assert.equal(h.session.getSnapshot().status?.resume_status, "STOPPED");
  assert.equal(h.session.getSnapshot().status?.can_resume, false);
});

function setupWithEvents() {
  const h = setup();
  const opened: string[] = [];
  const closed: string[] = [];
  const handlers: EventHandlers[] = [];
  h.api.events = (_thread, turn, listeners) => {
    opened.push(turn);
    handlers.push(listeners);
    return { close: () => { closed.push(turn); } };
  };
  return { ...h, opened, closed, handlers };
}

test("进度推送：拿到新轮编号后订阅该轮，事件按编号去重，收到 end 立即查询结果", async (t) => {
  const h = setupWithEvents(); t.after(h.session.connect()); await tick();
  const sent = h.session.ask("问题"); await tick();
  assert.deepEqual(h.opened, [], "新轮编号确定前不订阅，避免订阅到上一轮");
  h.setStatus(response("new", "RUNNING")); await h.session.refresh();
  assert.deepEqual(h.opened, ["new"]);
  const stream = h.handlers[0];
  stream.onEvent({ id: 1, type: "TOOL_CALL", callId: "c1", tool: "ai_web_search", query: "q" });
  stream.onEvent({ id: 1, type: "TOOL_CALL", callId: "c1", tool: "ai_web_search", query: "q" });
  stream.onEvent({ id: 2, type: "TOOL_RESULT", callId: "c1", success: true, kind: "search", count: 3 });
  stream.onProgress(response("new", "RUNNING", { next_node: "research_tasks", tool_call_count: 1 }));
  assert.deepEqual(h.session.getSnapshot().events.map((event) => event.id), [1, 2]);
  assert.equal(h.session.getSnapshot().status?.next_node, "research_tasks");
  assert.equal(h.session.getSnapshot().streaming, true);
  h.setStatus(response("new", "COMPLETED", { result: { thread_id: "test", turn_id: "new", answer: "推送结束后取回的回答" } }));
  stream.onEnd(response("new", "COMPLETED")); await tick(); await tick();
  assert.equal(h.session.getSnapshot().messages[1].text, "推送结束后取回的回答");
  assert.equal(h.session.getSnapshot().running, false);
  assert.deepEqual(h.closed, ["new"]);
  assert.equal(h.session.getSnapshot().events.length, 2, "结束后保留执行过程");
  h.ask.resolve(response("new", "COMPLETED", { answer: "推送结束后取回的回答" })); await sent;
  assert.deepEqual(h.opened, ["new"], "同一轮不重复订阅");
});

test("推送断开时标记为未连接，轮询继续；新会话后旧推送的事件被忽略", async (t) => {
  const h = setupWithEvents(); t.after(h.session.connect()); await tick();
  const sent = h.session.ask("问题"); await tick();
  h.setStatus(response("new", "RUNNING")); await h.session.refresh();
  const stream = h.handlers[0];
  stream.onEvent({ id: 1, type: "LLM_CALL", callId: "m1", stage: "EntryNode" });
  stream.onError();
  assert.equal(h.session.getSnapshot().streaming, false);
  h.setStatus(response("new", "COMPLETED", { result: { thread_id: "test", turn_id: "new", answer: "轮询拿到的回答" } }));
  await h.session.refresh();
  assert.equal(h.session.getSnapshot().messages[1].text, "轮询拿到的回答");
  h.session.newChat();
  assert.deepEqual(h.closed, ["new"]);
  stream.onEvent({ id: 2, type: "LLM_RESULT", callId: "m1", outcome: "OK" });
  stream.onEnd(response("new", "COMPLETED"));
  assert.deepEqual(h.session.getSnapshot().events, []);
  h.ask.resolve(response("new", "COMPLETED", { answer: "轮询拿到的回答" })); await sent;
});

test("刷新页面时若本轮仍在运行，直接订阅该轮并从头补发步骤", async (t) => {
  const h = setupWithEvents();
  h.setStatus(response("running-turn", "RUNNING"));
  t.after(h.session.connect()); await tick(); await tick();
  assert.deepEqual(h.opened, ["running-turn"]);
  assert.equal(h.session.getSnapshot().running, true);
});