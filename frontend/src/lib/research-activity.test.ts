import assert from "node:assert/strict";
import { test } from "node:test";
import type { ResearchEvent } from "./research-api";
import { activityRows, activitySummary, stageLabel } from "./research-activity";

const events: ResearchEvent[] = [
  { id: 1, type: "LLM_CALL", callId: "m1", stage: "ResearchPlanNode", attempt: 1 },
  { id: 2, type: "LLM_RESULT", callId: "m1", outcome: "OK", durationMillis: 4700 },
  { id: 3, type: "TOOL_CALL", callId: "t1", tool: "ai_web_search", query: "milvus latest release", taskId: "milvus" },
  { id: 4, type: "TOOL_CALL", callId: "t2", tool: "web_source_check", url: "https://milvus.io/docs/release_notes.md", taskId: "milvus" },
  { id: 5, type: "TOOL_RESULT", callId: "t1", success: true, kind: "search", provider: "tavily", count: 5 },
  { id: 6, type: "TOOL_RESULT", callId: "t2", success: false, kind: "page", fetchStatus: "FAILED", fetchError: "网页域名解析到非公网地址" },
  { id: 7, type: "TOOL_CALL", callId: "t3", tool: "read_skill", name: "version-check" },
  { id: 8, type: "TOOL_RESULT", callId: "t3", success: true, kind: "skill", name: "version-check", chars: 420 },
  { id: 9, type: "LLM_CALL", callId: "m2", stage: "TaskAgentLoop", attempt: 2 },
];

test("调用与结果按 callId 合并成一行，没有结果的调用显示进行中", () => {
  const rows = activityRows(events);
  assert.deepEqual(rows.map((row) => [row.title, row.detail, row.state]), [
    ["模型：拆分研究任务", "4.7 秒", "ok"],
    ["搜索：milvus latest release", "5 条结果（tavily）", "ok"],
    ["读取网页：milvus.io/docs/release_notes.md", "失败：网页域名解析到非公网地址", "failed"],
    ["加载研究技巧：version-check", "已加载（420 字）", "ok"],
    ["模型：子任务决定下一步（第 2 次）", "进行中", "running"],
  ]);
  assert.equal(rows[1].taskId, "milvus");
});

test("统计各类调用和失败次数；结果先于调用到达时不生成孤立行", () => {
  const rows = activityRows([{ id: 1, type: "TOOL_RESULT", callId: "x", success: true, kind: "search", count: 1 }, ...events]);
  assert.equal(rows.length, 5);
  assert.deepEqual(activitySummary(rows), { models: 2, searches: 1, pages: 1, skills: 1, failures: 1 });
});

test("模型调用失败显示原因，阶段名映射为中文", () => {
  const rows = activityRows([
    { id: 1, type: "LLM_CALL", callId: "m", stage: "FinalAnswerNode" },
    { id: 2, type: "LLM_RESULT", callId: "m", outcome: "CALL_FAILED", error: "Read timed out" },
  ]);
  assert.deepEqual([rows[0].title, rows[0].detail, rows[0].state], ["模型：撰写回答", "失败：Read timed out", "failed"]);
  assert.equal(stageLabel("research_tasks"), "执行研究任务");
  assert.equal(stageLabel("unknown_node"), "");
});