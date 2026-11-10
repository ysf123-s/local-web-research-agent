import assert from "node:assert/strict";
import { test } from "node:test";
import type { HistoryMessage, MessagePage, ResearchApi, ResearchResponse, ThreadPage } from "./research-api";
import { ResearchSession } from "./research-session";

const tick = () => new Promise<void>((resolve) => setImmediate(resolve));
const message = (id: string, turnId: string, role: "user" | "assistant", text: string): HistoryMessage => ({
  id, turnId, role, text, createdAt: "2026-10-06T12:00:00Z", sources: [], stopped: false,
});
function deferred<T>() {
  let resolve!: (value: T) => void;
  const promise = new Promise<T>((yes) => { resolve = yes; });
  return { promise, resolve };
}
function storage(): Storage {
  const values = new Map<string, string>();
  return { getItem: (key) => values.get(key) ?? null, setItem: (key, value) => { values.set(key, value); },
    removeItem: (key) => { values.delete(key); }, clear: () => values.clear(), key: (index) => [...values.keys()][index] ?? null,
    get length() { return values.size; } };
}
function setup() {
  const records = new Map<string, HistoryMessage[]>();
  const statuses = new Map<string, ResearchResponse>();
  const asks: { thread: string; question: string }[] = [];
  const resumes: string[] = [];
  const api: ResearchApi = {
    threads: async () => ({ items: [...records].reverse().map(([threadId, messages]) => ({
      threadId, title: messages[0]?.text ?? "会话", updatedAt: messages[0]?.createdAt ?? "2026-10-06T12:00:00Z", messageCount: messages.length, lastMessageId: messages.at(-1)?.id ?? "1",
    })), nextBeforeId: null }),
    messages: async (threadId) => ({ threadId, items: structuredClone(records.get(threadId) ?? []), nextBeforeId: null }),
    status: async (threadId) => statuses.get(threadId) ?? { thread_id: threadId, turn_id: "", resume_status: "NOT_FOUND" },
    ask: async (thread, question) => {
      asks.push({ thread, question });
      const turn = `turn-${asks.length}`;
      const messages = records.get(thread) ?? [];
      const answer = message(`a${asks.length}`, turn, "assistant", `回答：${question}`);
      answer.sources = [{ id: "W1", kind: "WEB", title: "文档", url: "https://example.com" }];
      records.set(thread, [...messages, message(`u${asks.length}`, turn, "user", question), answer]);
      const result = { thread_id: thread, turn_id: turn, execution_status: "SUCCESS", answer: answer.text, answer_sources: answer.sources };
      statuses.set(thread, { thread_id: thread, turn_id: turn, resume_status: "COMPLETED", result });
      return result;
    },
    resume: async (thread, turn) => {
      resumes.push(turn);
      const result = { thread_id: thread, turn_id: turn, answer: "继续后的回答", execution_status: "SUCCESS" };
      statuses.set(thread, { thread_id: thread, turn_id: turn, resume_status: "COMPLETED", result });
      return result;
    },
    stop: async (thread, turn) => ({ thread_id: thread, turn_id: turn, resume_status: "STOPPED" }),
  };
  return { records, statuses, asks, resumes, api, session: new ResearchSession(api, 1_000_000) };
}

test("两个会话创建后可以切回、恢复来源并继续原会话", async (t) => {
  const h = setup(); t.after(h.session.connect()); await tick();
  const first = h.session.getSnapshot().threadId;
  await h.session.ask("第一个问题"); await tick();
  h.session.newChat();
  const second = h.session.getSnapshot().threadId;
  await h.session.ask("第二个问题"); await tick();
  assert.equal(h.session.getSnapshot().threads.length, 2);
  await h.session.selectChat(first);
  assert.deepEqual(h.session.getSnapshot().messages.map((item) => item.text), ["第一个问题", "回答：第一个问题"]);
  assert.equal(h.session.getSnapshot().messages[1].sources?.[0].id, "W1");
  await h.session.ask("第一个的追问");
  assert.equal(h.asks[2].thread, first);
  await h.session.selectChat(second);
  assert.equal(h.session.getSnapshot().messages[0].text, "第二个问题");
  assert.equal(h.records.get(first)?.length, 4);
});

test("会话列表读取较慢时，新回答触发的刷新仍会执行", async (t) => {
  const h = setup();
  const firstPage = deferred<ThreadPage>();
  const list = h.api.threads;
  let requests = 0;
  h.api.threads = async () => ++requests === 1 ? firstPage.promise : list();
  t.after(h.session.connect()); await tick();
  const first = h.session.getSnapshot().threadId;
  await h.session.ask("列表读取期间完成的问题");
  h.session.newChat();
  firstPage.resolve({ items: [], nextBeforeId: null }); await tick();
  assert.equal(h.session.getSnapshot().threads[0]?.threadId, first);
  assert.equal(h.session.getSnapshot().historyLoading, false);
});

test("刷新用服务端原文替换旧缓存，重开页面用会话编号恢复而不重发问题", async (t) => {
  const h = setup(); const cache = storage(); const preferences = storage();
  const disconnect = h.session.connect(cache, preferences); await tick();
  await h.session.ask("保留的对话"); await tick();
  const thread = h.session.getSnapshot().threadId;
  disconnect();
  const saved = JSON.parse(cache.getItem("local-research-chat-v1")!);
  saved.messages[1].text = "过期缓存";
  cache.setItem("local-research-chat-v1", JSON.stringify(saved));
  const refreshed = new ResearchSession(h.api); t.after(refreshed.connect(cache, preferences)); await tick();
  assert.equal(refreshed.getSnapshot().messages[1].text, "回答：保留的对话");
  const reopened = new ResearchSession(h.api); t.after(reopened.connect(undefined, preferences)); await tick();
  assert.equal(reopened.getSnapshot().threadId, thread);
  assert.equal(reopened.getSnapshot().messages.length, 2);
  assert.equal(h.asks.length, 1);
});

test("切换较慢旧会话或分页时，迟到请求不能覆盖新会话", async (t) => {
  const h = setup(); t.after(h.session.connect()); await tick();
  const slow = deferred<MessagePage>();
  h.api.messages = async (threadId) => threadId === "slow" ? slow.promise : ({ threadId, items: [message("20", "t", "user", "正确会话")], nextBeforeId: null });
  const selecting = h.session.selectChat("slow");
  await h.session.selectChat("fast");
  slow.resolve({ threadId: "slow", items: [message("1", "t", "user", "迟到消息")], nextBeforeId: null }); await selecting;
  assert.equal(h.session.getSnapshot().threadId, "fast");
  assert.equal(h.session.getSnapshot().messages[0].text, "正确会话");

  const older = deferred<MessagePage>();
  h.api.messages = async (threadId, before) => before ? older.promise : ({ threadId, items: [message("10", "t", "user", "最近消息")], nextBeforeId: "10" });
  await h.session.selectChat("paged");
  const loading = h.session.loadOlder();
  h.session.newChat();
  older.resolve({ threadId: "paged", items: [message("1", "t", "user", "旧页")], nextBeforeId: null }); await loading;
  assert.deepEqual(h.session.getSnapshot().messages, []);
});

test("分页向前追加、不重复消息，读取失败时可以重试", async (t) => {
  const h = setup(); t.after(h.session.connect()); await tick();
  h.api.messages = async (threadId, before) => ({ threadId,
    items: before ? [message("1", "t", "user", "最早"), message("2", "t", "assistant", "已有")]
      : [message("2", "t", "assistant", "已有"), message("3", "t", "user", "最新")],
    nextBeforeId: before ? null : "2" });
  await h.session.selectChat("paged"); await h.session.loadOlder();
  assert.deepEqual(h.session.getSnapshot().messages.map((item) => item.id), ["1", "2", "3"]);
  h.api.messages = async () => { throw new Error("暂时断开"); };
  await h.session.selectChat("error");
  assert.equal(h.session.getSnapshot().ready, false);
  h.api.messages = async (threadId) => ({ threadId, items: [], nextBeforeId: null });
  await h.session.refresh();
  assert.equal(h.session.getSnapshot().ready, true);
});

test("打开中断和已停止会话只查询；运行中禁止切换，手动继续使用原轮次", async (t) => {
  const h = setup(); t.after(h.session.connect()); await tick();
  h.records.set("interrupted", [message("1", "original-turn", "user", "原问题")]);
  h.statuses.set("interrupted", { thread_id: "interrupted", turn_id: "original-turn", resume_status: "RESUMABLE", can_resume: true });
  await h.session.selectChat("interrupted");
  assert.equal(h.session.getSnapshot().messages.length, 2);
  assert.equal(h.resumes.length, 0);
  await h.session.resume();
  assert.deepEqual(h.resumes, ["original-turn"]);
  assert.equal(h.session.getSnapshot().messages.length, 2);
  assert.equal(h.session.getSnapshot().messages[1].text, "继续后的回答");
  h.records.set("stopped", [message("2", "stop-turn", "user", "已停止的问题")]);
  h.statuses.set("stopped", { thread_id: "stopped", turn_id: "stop-turn", resume_status: "STOPPED", can_resume: false });
  await h.session.selectChat("stopped");
  assert.match(h.session.getSnapshot().messages[1].text, /已停止/);
  h.records.set("running", [message("3", "run-turn", "user", "执行中的问题")]);
  h.statuses.set("running", { thread_id: "running", turn_id: "run-turn", resume_status: "RUNNING" });
  await h.session.selectChat("running");
  await h.session.selectChat("stopped"); h.session.newChat();
  assert.equal(h.session.getSnapshot().threadId, "running");
  assert.equal(h.session.getSnapshot().running, true);
  assert.equal(h.asks.length, 0);
});
