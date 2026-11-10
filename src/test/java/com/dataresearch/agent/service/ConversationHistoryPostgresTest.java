package com.dataresearch.agent.service;

import com.dataresearch.agent.mapper.ConversationEventMapper;
import com.dataresearch.agent.support.MyBatisTestSupport;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "RESEARCH_TEST_PG_URL", matches = ".+")
class ConversationHistoryPostgresTest {
    private String schema;
    private JdbcTemplate jdbc;
    private ConversationHistoryService history;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void createSchema() throws Exception {
        schema = "chat_history_test_" + UUID.randomUUID().toString().replace("-", "");
        try (Connection connection = connect()) {
            connection.createStatement().execute("CREATE SCHEMA " + schema);
            connection.setSchema(schema);
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/schema.sql"));
        }
        var dataSource = new PGSimpleDataSource();
        dataSource.setURL(System.getenv("RESEARCH_TEST_PG_URL"));
        dataSource.setUser(System.getenv("RESEARCH_TEST_PG_USER"));
        dataSource.setPassword(System.getenv("RESEARCH_TEST_PG_PASSWORD"));
        dataSource.setCurrentSchema(schema);
        jdbc = new JdbcTemplate(dataSource);
        history = new ConversationHistoryService(MyBatisTestSupport.mapper(jdbc.getDataSource(), ConversationEventMapper.class), mapper);
    }

    @AfterEach
    void removeSchema() throws Exception {
        if (schema != null) try (Connection connection = connect()) {
            connection.createStatement().execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
    }

    private Connection connect() throws Exception {
        return DriverManager.getConnection(System.getenv("RESEARCH_TEST_PG_URL"),
                System.getenv("RESEARCH_TEST_PG_USER"), System.getenv("RESEARCH_TEST_PG_PASSWORD"));
    }

    private long append(String thread, String turn, String type, Map<String, Object> payload) throws Exception {
        return jdbc.queryForObject("""
                INSERT INTO conversation_event(thread_id, turn_id, event_type, payload)
                VALUES (?, ?, ?, ?::jsonb) RETURNING id
                """, Long.class, thread, turn, type, mapper.writeValueAsString(payload));
    }

    @Test
    void listsAndPagesConversationsByLastVisibleMessageWithFirstQuestionTitle() throws Exception {
        assertTrue(history.threads(Long.MAX_VALUE, 30).items().isEmpty());
        append("old", "a", "USER_MESSAGE", Map.of("text", "第一条\n  问题"));
        append("old", "a", "ASSISTANT_MESSAGE", Map.of("text", "旧回答"));
        append("new", "b", "USER_MESSAGE", Map.of("text", "😀".repeat(45)));
        append("tool-only", "c", "TOOL_RESULT", Map.of("secret", "not displayed"));
        append("old", "a", "LLM_RESULT", Map.of("secret", "not displayed"));
        var first = history.threads(Long.MAX_VALUE, 1);
        assertEquals("new", first.items().get(0).threadId());
        assertEquals(40, first.items().get(0).title().codePointCount(0, first.items().get(0).title().length()) - 1);
        var second = history.threads(Long.parseLong(first.nextBeforeId()), 1);
        assertEquals("old", second.items().get(0).threadId());
        assertEquals("第一条 问题", second.items().get(0).title());
        assertEquals(2, second.items().get(0).messageCount());
        assertNull(second.nextBeforeId());
    }

    @Test
    void readsOriginalStoppedAndCompactedMessagesAndSourcesWithoutInternalPayload() throws Exception {
        append("thread", "stopped", "USER_MESSAGE", Map.of("text", "停止的问题"));
        append("thread", "stopped", "ASSISTANT_MESSAGE", Map.of("text", "旧格式回答"));
        jdbc.update("INSERT INTO research_turn_stop(thread_id,turn_id) VALUES ('thread','stopped')");
        append("thread", "active", "COMPACTION", Map.of("summary", "摘要不是原文"));
        append("thread", "active", "USER_MESSAGE", Map.of("text", "新问题"));
        append("thread", "active", "ASSISTANT_MESSAGE", Map.of("text", "带来源的回答", "result", Map.of(
                "answer_sources", List.of(Map.of("id", "W1", "kind", "WEB", "title", "文档", "url", "https://example.com", "internal", "hidden")),
                "internal", "hidden")));
        append("thread", "active", "TOOL_RESULT", Map.of("text", "工具内容"));
        append("other", "x", "USER_MESSAGE", Map.of("text", "别的会话"));
        var messages = history.messages("thread", Long.MAX_VALUE, 50).items();
        assertEquals(List.of("停止的问题", "旧格式回答", "新问题", "带来源的回答"), messages.stream().map(ConversationHistoryService.ChatMessage::text).toList());
        assertTrue(messages.get(0).stopped());
        assertTrue(messages.get(1).sources().isEmpty());
        assertEquals("W1", messages.get(3).sources().get(0).id());
        assertFalse(mapper.writeValueAsString(messages).contains("internal"));
        assertFalse(messages.get(3).stopped());
    }

    @Test
    void messageCursorLoadsOlderRowsInChronologicalOrderWithoutDuplicates() throws Exception {
        for (int i = 0; i < 5; i++) append("thread", "turn" + i, "USER_MESSAGE", Map.of("text", "问题" + i));
        var newest = history.messages("thread", Long.MAX_VALUE, 2);
        assertEquals(List.of("问题3", "问题4"), newest.items().stream().map(ConversationHistoryService.ChatMessage::text).toList());
        var older = history.messages("thread", Long.parseLong(newest.nextBeforeId()), 2);
        assertEquals(List.of("问题1", "问题2"), older.items().stream().map(ConversationHistoryService.ChatMessage::text).toList());
        var oldest = history.messages("thread", Long.parseLong(older.nextBeforeId()), 2);
        assertEquals("问题0", oldest.items().get(0).text());
        assertNull(oldest.nextBeforeId());
    }

    @Test
    void rejectsInvalidPaginationAndMissingThreadsWithoutChangingData() {
        assertThrows(ResponseStatusException.class, () -> history.threads(0, 50));
        assertThrows(ResponseStatusException.class, () -> history.threads(Long.MAX_VALUE, 101));
        assertThrows(ResponseStatusException.class, () -> history.messages(" ", Long.MAX_VALUE, 1));
        assertEquals(404, assertThrows(ResponseStatusException.class,
                () -> history.messages("missing", Long.MAX_VALUE, 50)).getStatusCode().value());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM conversation_event", Integer.class));
    }
}
