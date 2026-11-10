package com.dataresearch.agent.service;

import com.dataresearch.agent.mapper.ConversationEventMapper;
import com.dataresearch.agent.mapper.ConversationEventMapper.MessageRow;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 只读展示原始消息，包括已停止轮次和已压缩轮次的原文。 */
@Service
public class ConversationHistoryService {
    private final ConversationEventMapper events;
    private final ObjectMapper mapper;

    public ConversationHistoryService(ConversationEventMapper events, ObjectMapper mapper) {
        this.events = events;
        this.mapper = mapper;
    }

    public ThreadPage threads(long beforeId, int limit) {
        validatePage(beforeId, limit);
        // 多读取一条，用来判断是否还有下一页；游标取本页最后一项的消息编号。
        List<ThreadSummary> rows = events.threads(beforeId, limit + 1).stream().map(row -> new ThreadSummary(
                row.threadId(), title(row.title()), row.updatedAt().toInstant().toString(),
                row.messageCount(), Long.toString(row.lastMessageId()))).toList();
        boolean more = rows.size() > limit;
        List<ThreadSummary> items = List.copyOf(rows.subList(0, Math.min(limit, rows.size())));
        return new ThreadPage(items, more ? items.get(items.size() - 1).lastMessageId() : null);
    }

    public MessagePage messages(String threadId, long beforeId, int limit) {
        validatePage(beforeId, limit);
        if (threadId == null || threadId.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "会话编号不能为空");
        }
        if (!events.threadExists(threadId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "会话不存在");
        }
        List<ChatMessage> rows = events.messages(threadId, beforeId, limit + 1).stream().map(this::message).toList();
        boolean more = rows.size() > limit;
        List<ChatMessage> items = new ArrayList<>(rows.subList(0, Math.min(limit, rows.size())));
        String next = more ? items.get(items.size() - 1).id() : null;
        // 查询先取最新消息，展示前反转为从旧到新的对话顺序。
        Collections.reverse(items);
        return new MessagePage(threadId, List.copyOf(items), next);
    }

    private ChatMessage message(MessageRow row) {
        try {
            JsonNode payload = mapper.readTree(row.payload());
            List<Source> sources = new ArrayList<>();
            // 只返回用于展示的引用字段，不暴露工具参数、提示词或原始结果对象。
            JsonNode savedSources = payload.path("result").path("answer_sources");
            if (savedSources.isArray()) {
                for (JsonNode source : savedSources) {
                    if (source.path("id").isTextual()) {
                        sources.add(new Source(source.path("id").asText(), source.path("kind").asText(""),
                                source.path("title").asText(""), source.path("url").asText("")));
                    }
                }
            }
            return new ChatMessage(Long.toString(row.id()), row.turnId(),
                    "USER_MESSAGE".equals(row.eventType()) ? "user" : "assistant",
                    payload.path("text").asText(""), row.createdAt().toInstant().toString(), List.copyOf(sources), row.stopped());
        } catch (IOException exception) {
            throw new IllegalStateException("读取聊天记录失败", exception);
        }
    }

    private static String title(String question) {
        String text = question == null ? "" : question.replaceAll("\\s+", " ").trim();
        if (text.isEmpty()) return "未命名会话";
        int count = text.codePointCount(0, text.length());
        return count <= 40 ? text : text.substring(0, text.offsetByCodePoints(0, 40)) + "…";
    }

    private static void validatePage(long beforeId, int limit) {
        if (beforeId < 1 || limit < 1 || limit > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "分页大小必须为 1～100，游标必须为正数");
        }
    }

    public record Source(String id, String kind, String title, String url) { }
    public record ThreadSummary(String threadId, String title, String updatedAt, long messageCount, String lastMessageId) { }
    public record ChatMessage(String id, String turnId, String role, String text, String createdAt,
                              List<Source> sources, boolean stopped) { }
    public record ThreadPage(List<ThreadSummary> items, String nextBeforeId) { }
    public record MessagePage(String threadId, List<ChatMessage> items, String nextBeforeId) { }
}
