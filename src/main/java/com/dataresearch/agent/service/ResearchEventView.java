package com.dataresearch.agent.service;

import com.dataresearch.agent.context.ConversationEventStore.TurnEvent;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 把事件档案里的原始记录转成推送给前端的精简视图：只保留步骤、参数和结果摘要。
 * 网页正文、检索原文和回答全文不随进度推送，最终结果仍由 /research/status 返回。
 */
public final class ResearchEventView {

    static final int MAX_TEXT = 300;
    static final int MAX_ITEMS = 5;
    private static final List<String> CALL_ARGUMENTS = List.of("taskId", "query", "url", "name", "mode", "trigger");

    private ResearchEventView() { }

    public static Map<String, Object> of(TurnEvent event) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", event.id());
        view.put("type", event.type().name());
        if (event.callId() != null) view.put("callId", event.callId());
        if (event.createdAt() != null) view.put("at", event.createdAt().toString());
        JsonNode payload = event.payload();
        switch (event.type()) {
            case ASSISTANT_MESSAGE -> putText(view, "node", payload.path("node"));
            case LLM_CALL -> {
                putText(view, "stage", payload.path("stage"));
                view.put("attempt", payload.path("attempt").asInt(1));
            }
            case LLM_RESULT -> {
                putText(view, "outcome", payload.path("outcome"));
                view.put("durationMillis", payload.path("durationMillis").asLong());
                putNumber(view, "promptTokens", payload.path("promptTokens"));
                putNumber(view, "completionTokens", payload.path("completionTokens"));
                putText(view, "error", payload.path("error"));
            }
            case TOOL_CALL -> {
                putText(view, "tool", payload.path("toolName"));
                JsonNode arguments = payload.path("arguments");
                for (String key : CALL_ARGUMENTS) putText(view, key, arguments.path(key));
            }
            case TOOL_RESULT -> {
                view.put("success", payload.path("success").asBoolean());
                view.putAll(result(payload.path("result")));
            }
            case USER_MESSAGE, COMPACTION -> { }
        }
        return view;
    }

    /** 按结果的结构识别工具类型；工具名只在调用事件里，前端按 callId 关联。 */
    private static Map<String, Object> result(JsonNode result) {
        Map<String, Object> summary = new LinkedHashMap<>();
        JsonNode hits = result.isArray() ? result : result.path("hits");
        if (hits.isArray()) {
            summary.put("kind", "local");
            summary.put("count", hits.size());
            summary.put("titles", texts(hits, "parentTitle"));
            putText(summary, "channelErrors", result.path("channelErrors"));
        }
        else if (result.path("sources").isArray()) {
            JsonNode sources = result.path("sources");
            summary.put("kind", "search");
            putText(summary, "provider", result.path("provider"));
            summary.put("count", sources.size());
            List<Map<String, Object>> items = new ArrayList<>();
            for (JsonNode source : sources) {
                if (items.size() == MAX_ITEMS) break;
                Map<String, Object> item = new LinkedHashMap<>();
                putText(item, "title", source.path("title"));
                putText(item, "url", source.path("url"));
                items.add(item);
            }
            summary.put("sources", items);
            putText(summary, "fallbackReason", result.path("fallbackReason"));
        }
        else if (result.has("fetchStatus")) {
            summary.put("kind", "page");
            for (String key : List.of("url", "title", "fetchStatus", "fetchedBy", "fetchError")) {
                putText(summary, key, result.path(key));
            }
        }
        else if (result.has("chars")) {
            summary.put("kind", "skill");
            putText(summary, "name", result.path("name"));
            summary.put("chars", result.path("chars").asInt());
        }
        else if (result.has("error")) {
            summary.put("kind", "error");
            putText(summary, "error", result.path("error"));
        }
        else {
            summary.put("kind", "other");
        }
        return summary;
    }

    private static List<String> texts(JsonNode items, String field) {
        List<String> values = new ArrayList<>();
        for (JsonNode item : items) {
            if (values.size() == MAX_ITEMS) break;
            String value = text(item.path(field));
            if (value != null && !values.contains(value)) values.add(value);
        }
        return values;
    }

    private static void putText(Map<String, Object> target, String key, JsonNode node) {
        String value = text(node);
        if (value != null) target.put(key, value);
    }

    private static void putNumber(Map<String, Object> target, String key, JsonNode node) {
        if (node.isNumber()) target.put(key, node.numberValue());
    }

    private static String text(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) return null;
        String value = node.isValueNode() ? node.asText() : node.isEmpty() ? "" : node.toString();
        if (value.isBlank()) return null;
        return value.length() > MAX_TEXT ? value.substring(0, MAX_TEXT) + "…" : value;
    }
}