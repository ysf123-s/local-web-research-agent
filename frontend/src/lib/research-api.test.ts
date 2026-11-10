import assert from "node:assert/strict";
import { test } from "node:test";
import { indexSource } from "./research-api";

test("资料入库发送原文到向量索引接口", async (t) => {
  const originalFetch = globalThis.fetch;
  t.after(() => { globalThis.fetch = originalFetch; });
  let request: { url: string; init?: RequestInit } | undefined;
  globalThis.fetch = async (input, init) => {
    request = { url: String(input), init };
    return new Response(JSON.stringify({ sourceId: "guide.md", chunkCount: 2 }), {
      status: 200,
      headers: { "content-type": "application/json" },
    });
  };

  const result = await indexSource("guide.md", "LOCAL", "# 使用说明\n内容");
  assert.deepEqual(result, { sourceId: "guide.md", chunkCount: 2 });
  assert.equal(request?.url, "/api/research/sources?sourceId=guide.md&sourceType=LOCAL");
  assert.equal(request?.init?.method, "POST");
  assert.equal(request?.init?.headers && (request.init.headers as Record<string, string>)["content-type"], "text/plain; charset=utf-8");
  assert.equal(request?.init?.body, "# 使用说明\n内容");
});
