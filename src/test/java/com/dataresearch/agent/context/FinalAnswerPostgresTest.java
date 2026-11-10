package com.dataresearch.agent.context;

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

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 使用真实 SQL 和独立连接，所有操作限定在可清理的临时 schema 中。 */
@EnabledIfEnvironmentVariable(named = "RESEARCH_TEST_PG_URL", matches = ".+")
class FinalAnswerPostgresTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private String schema;
    private PGSimpleDataSource dataSource;
    private JdbcTemplate jdbc;

    @BeforeEach
    void createSchema() throws Exception {
        schema = "final_answer_test_" + UUID.randomUUID().toString().replace("-", "");
        try (Connection connection = connection()) {
            connection.createStatement().execute("CREATE SCHEMA " + schema);
            connection.setSchema(schema);
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/schema.sql"));
        }
        dataSource = new PGSimpleDataSource();
        dataSource.setURL(System.getenv("RESEARCH_TEST_PG_URL"));
        dataSource.setUser(System.getenv("RESEARCH_TEST_PG_USER"));
        dataSource.setPassword(System.getenv("RESEARCH_TEST_PG_PASSWORD"));
        dataSource.setCurrentSchema(schema);
        jdbc = new JdbcTemplate(dataSource);
    }

    @AfterEach
    void removeSchema() throws Exception {
        if (schema != null) {
            try (Connection connection = connection()) {
                connection.createStatement().execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
            }
        }
    }

    private Connection connection() throws Exception {
        return DriverManager.getConnection(System.getenv("RESEARCH_TEST_PG_URL"),
                System.getenv("RESEARCH_TEST_PG_USER"), System.getenv("RESEARCH_TEST_PG_PASSWORD"));
    }

    private ConversationEventStore store(JdbcTemplate template) {
        return store(MyBatisTestSupport.mapper(template.getDataSource(), ConversationEventMapper.class));
    }

    private ConversationEventStore store(ConversationEventMapper events) {
        return new ConversationEventStore(events, mapper);
    }

    private ConversationEventMapper racingMapper(CyclicBarrier barrier) {
        var delegate = MyBatisTestSupport.mapper(dataSource, ConversationEventMapper.class);
        var intercepted = spy(delegate);
        doAnswer(invocation -> {
            barrier.await(10, TimeUnit.SECONDS);
            return delegate.insertFinalAnswer(invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2));
        }).when(intercepted).insertFinalAnswer(eq("thread"), eq("turn"), anyString());
        return intercepted;
    }

    @Test
    void commitsTextAndCompleteResultInOneRowAndRebuiltStoreReadsIt() {
        var events = store(jdbc);
        long user = events.appendUser("thread", "turn", "question");
        var expected = FinalAnswerStoreTest.result("saved answer", "PARTIAL");
        assertEquals(expected, events.saveFinalAnswer("thread", "turn", user, expected));
        var rebuilt = store(new JdbcTemplate(dataSource));
        assertEquals(expected, rebuilt.findFinalAnswer("thread", "turn", user).orElseThrow());
        assertEquals(expected, rebuilt.saveFinalAnswer("thread", "turn", user, FinalAnswerStoreTest.result("different", "SUCCESS")));
        var history = rebuilt.history("thread", user, Long.MAX_VALUE);
        assertEquals(1, history.size());
        assertEquals("saved answer", history.get(0).payload().path("text").textValue());
        assertTrue(history.get(0).payload().path("complete").booleanValue());
        assertEquals(mapper.valueToTree(expected), history.get(0).payload().path("result"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void twoConnectionsRacingToInsertReturnOneIdenticalSavedResult() throws Exception {
        long user = store(jdbc).appendUser("thread", "turn", "question");
        var barrier = new CyclicBarrier(2);
        ConversationEventMapper first = racingMapper(barrier);
        ConversationEventMapper second = racingMapper(barrier);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var a = executor.submit(() -> store(first).saveFinalAnswer("thread", "turn", user,
                    FinalAnswerStoreTest.result("first candidate", "SUCCESS")));
            var b = executor.submit(() -> store(second).saveFinalAnswer("thread", "turn", user,
                    FinalAnswerStoreTest.result("second candidate", "SUCCESS")));
            var result = a.get(20, TimeUnit.SECONDS);
            assertEquals(result, b.get(20, TimeUnit.SECONDS));
            assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM conversation_event WHERE event_type = 'ASSISTANT_MESSAGE'", Integer.class));
            assertEquals(result, store(jdbc).findFinalAnswer("thread", "turn", user).orElseThrow());
        }
        finally { executor.shutdownNow(); }
    }

    @Test
    void oldDuplicateHistorySurvivesIndexCreationAndCannotBeReused() throws Exception {
        var events = store(jdbc);
        long user = events.appendUser("thread", "legacy", "old question");
        events.appendAssistant("thread", "legacy", "old answer one");
        events.appendAssistant("thread", "legacy", "old answer two");
        try (Connection connection = dataSource.getConnection()) {
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/schema.sql"));
        }
        assertTrue(assertThrows(IllegalStateException.class, () -> events.findFinalAnswer("thread", "legacy", user))
                .getMessage().contains("多条"));
        assertEquals(2, events.history("thread", user, Long.MAX_VALUE).size());
        long single = events.appendUser("thread", "legacy-single", "question");
        events.appendAssistant("thread", "legacy-single", "only text");
        assertTrue(assertThrows(IllegalStateException.class, () -> events.saveFinalAnswer("thread", "legacy-single", single,
                FinalAnswerStoreTest.result("new answer", "SUCCESS"))).getMessage().contains("旧格式"));
        assertEquals(3, jdbc.queryForObject("SELECT count(*) FROM conversation_event WHERE event_type = 'ASSISTANT_MESSAGE'", Integer.class));
    }

    @Test
    void corruptCommittedResultIsAnErrorRatherThanAMissingResult() {
        var events = store(jdbc);
        long user = events.appendUser("thread", "turn", "question");
        events.saveFinalAnswer("thread", "turn", user, FinalAnswerStoreTest.result("answer", "SUCCESS"));
        jdbc.update("UPDATE conversation_event SET payload = jsonb_set(payload, '{complete}', 'false'::jsonb) WHERE event_type = 'ASSISTANT_MESSAGE'");
        assertThrows(IllegalStateException.class, () -> events.findFinalAnswer("thread", "turn", user));
        assertThrows(IllegalStateException.class, () -> events.saveFinalAnswer("thread", "turn", user,
                FinalAnswerStoreTest.result("replacement", "SUCCESS")));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM conversation_event WHERE event_type = 'ASSISTANT_MESSAGE'", Integer.class));
    }
}
