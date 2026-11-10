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

/** 使用真实 PostgreSQL 事务和隔离的临时 schema（数据库命名空间），验证 DIRECT 回答存档。 */
@EnabledIfEnvironmentVariable(named = "RESEARCH_TEST_PG_URL", matches = ".+")
class DirectAnswerPostgresTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private String schema;
    private PGSimpleDataSource dataSource;
    private JdbcTemplate jdbc;

    @BeforeEach
    void createSchema() throws Exception {
        schema = "direct_answer_test_" + UUID.randomUUID().toString().replace("-", "");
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

    private ConversationEventStore.DirectAnswer direct(String answer) {
        return new ConversationEventStore.DirectAnswer("DIRECT", "SIMPLE", answer, "");
    }

    private ConversationEventStore store(ConversationEventMapper events) {
        return new ConversationEventStore(events, mapper);
    }

    private ConversationEventMapper racingMapper(CyclicBarrier barrier) {
        var delegate = MyBatisTestSupport.mapper(dataSource, ConversationEventMapper.class);
        var intercepted = spy(delegate);
        doAnswer(invocation -> {
            barrier.await(10, TimeUnit.SECONDS);
            return delegate.insertDirectAnswer(invocation.getArgument(0), invocation.getArgument(1), invocation.getArgument(2));
        }).when(intercepted).insertDirectAnswer(eq("thread"), eq("turn"), anyString());
        return intercepted;
    }

    @Test
    void oneRowContainsTheCompleteResultAndARebuiltStoreReusesIt() {
        var events = store(jdbc);
        long user = events.appendUser("thread", "turn", "question");
        assertEquals(direct("Hello."), events.saveDirectAnswer("thread", "turn", user, direct("Hello.")));
        var rebuilt = store(new JdbcTemplate(dataSource));
        assertEquals(direct("Hello."), rebuilt.findDirectAnswer("thread", "turn", user).orElseThrow());
        assertEquals(direct("Hello."), rebuilt.saveDirectAnswer("thread", "turn", user, direct("different")));
        assertThrows(ConversationEventStore.InvalidDirectAnswer.class,
                () -> rebuilt.findDirectAnswer("thread", "turn", user + 1));
        var history = rebuilt.history("thread", user, Long.MAX_VALUE);
        assertEquals(1, history.size());
        assertEquals("Hello.", history.get(0).payload().path("text").textValue());
        assertEquals(mapper.valueToTree(direct("Hello.")), history.get(0).payload().path("result"));
        assertTrue(history.get(0).payload().path("complete").booleanValue());
    }

    @Test
    @SuppressWarnings("unchecked")
    void concurrentConnectionsReturnTheSameSingleCommittedResult() throws Exception {
        long user = store(jdbc).appendUser("thread", "turn", "question");
        var barrier = new CyclicBarrier(2);
        ConversationEventMapper first = racingMapper(barrier);
        ConversationEventMapper second = racingMapper(barrier);
        var executor = Executors.newFixedThreadPool(2);
        try {
            var a = executor.submit(() -> store(first).saveDirectAnswer("thread", "turn", user, direct("first")));
            var b = executor.submit(() -> store(second).saveDirectAnswer("thread", "turn", user, direct("second")));
            var committed = a.get(20, TimeUnit.SECONDS);
            assertEquals(committed, b.get(20, TimeUnit.SECONDS));
            assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM conversation_event WHERE event_type = 'ASSISTANT_MESSAGE'", Integer.class));
            assertEquals(committed, store(jdbc).findDirectAnswer("thread", "turn", user).orElseThrow());
        }
        finally { executor.shutdownNow(); }
    }

    @Test
    void legacyAndCorruptRecordsArePreservedButCannotBeReplayed() throws Exception {
        var events = store(jdbc);
        long legacy = events.appendUser("thread", "legacy", "old question");
        events.appendAssistant("thread", "legacy", "old answer");
        assertThrows(ConversationEventStore.InvalidDirectAnswer.class,
                () -> events.findDirectAnswer("thread", "legacy", legacy));
        assertThrows(ConversationEventStore.InvalidDirectAnswer.class,
                () -> events.saveDirectAnswer("thread", "legacy", legacy, direct("replacement")));

        long corrupt = events.appendUser("thread", "corrupt", "question");
        events.saveDirectAnswer("thread", "corrupt", corrupt, direct("answer"));
        jdbc.update("UPDATE conversation_event SET payload = jsonb_set(payload, '{complete}', 'false'::jsonb) "
                + "WHERE turn_id = 'corrupt' AND event_type = 'ASSISTANT_MESSAGE'");
        assertThrows(ConversationEventStore.InvalidDirectAnswer.class,
                () -> events.findDirectAnswer("thread", "corrupt", corrupt));
        assertThrows(ConversationEventStore.InvalidDirectAnswer.class,
                () -> events.saveDirectAnswer("thread", "corrupt", corrupt, direct("replacement")));

        long duplicate = events.appendUser("thread", "duplicate", "question");
        events.appendAssistant("thread", "duplicate", "first old answer");
        events.appendAssistant("thread", "duplicate", "second old answer");
        assertThrows(ConversationEventStore.InvalidDirectAnswer.class,
                () -> events.findDirectAnswer("thread", "duplicate", duplicate));
        assertThrows(ConversationEventStore.InvalidDirectAnswer.class,
                () -> events.saveDirectAnswer("thread", "duplicate", duplicate, direct("replacement")));
        assertEquals(4, jdbc.queryForObject("SELECT count(*) FROM conversation_event WHERE event_type = 'ASSISTANT_MESSAGE'", Integer.class));
    }
}
