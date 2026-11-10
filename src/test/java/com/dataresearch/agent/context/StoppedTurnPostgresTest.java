package com.dataresearch.agent.context;

import com.dataresearch.agent.service.ResearchStopStore;
import com.dataresearch.agent.mapper.ConversationEventMapper;
import com.dataresearch.agent.mapper.ResearchStopMapper;
import com.dataresearch.agent.support.MyBatisTestSupport;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 通过独立的 PostgreSQL 连接，分别强制复现停止与回答写入竞争的两种先后顺序。 */
@EnabledIfEnvironmentVariable(named = "RESEARCH_TEST_PG_URL", matches = ".+")
class StoppedTurnPostgresTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private String schema;
    private PGSimpleDataSource dataSource;
    private JdbcTemplate jdbc;

    @BeforeEach
    void createSchema() throws Exception {
        schema = "stopped_turn_test_" + UUID.randomUUID().toString().replace("-", "");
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
        if (schema == null) return;
        try (Connection connection = connection()) {
            connection.createStatement().execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
    }

    @Test
    void stopLockWinsBeforeEitherKindOfAnswer() throws Exception {
        for (String kind : List.of("direct", "final")) {
            String turn = "stop-first-" + kind;
            long userId = events(jdbc, null).appendUser("thread", turn, "question");
            CountDownLatch stopLocked = new CountDownLatch(1);
            CountDownLatch releaseStop = new CountDownLatch(1);
            CountDownLatch answerTrying = new CountDownLatch(1);
            ResearchStopStore stops = stops(pausingMapper(stopLocked, releaseStop, true));
            ResearchStopStore answerStops = stops(pausingMapper(answerTrying, null, false));
            ConversationEventStore events = events(jdbc, answerStops);
            var executor = Executors.newFixedThreadPool(2);
            try {
                var stop = executor.submit(() -> stops.request("thread", turn));
                assertTrue(stopLocked.await(10, TimeUnit.SECONDS));
                var answer = executor.submit(() -> save(events, kind, turn, userId));
                assertTrue(answerTrying.await(10, TimeUnit.SECONDS));
                releaseStop.countDown();
                stop.get(10, TimeUnit.SECONDS);
                ExecutionException failure = assertThrows(ExecutionException.class,
                        () -> answer.get(10, TimeUnit.SECONDS));
                assertInstanceOf(ResearchStopStore.Stopped.class, failure.getCause());
                assertEquals(0, assistantCount(turn));
                assertTrue(stops.requested("thread", turn));
            }
            finally {
                releaseStop.countDown();
                executor.shutdownNow();
            }
        }
    }

    @Test
    void answerLockWinsThenStopExcludesTheEntireTurnFromLaterHistory() throws Exception {
        var base = events(jdbc, null);
        long earlierUser = base.appendUser("thread", "earlier", "earlier question");
        long earlierAnswer = base.appendAssistant("thread", "earlier", "earlier answer");
        List<Long> expectedHistory = new ArrayList<>(List.of(earlierUser, earlierAnswer));
        for (String kind : List.of("direct", "final")) {
            String turn = "answer-first-" + kind;
            long userId = base.appendUser("thread", turn, "stopped question " + kind);
            CountDownLatch answerLocked = new CountDownLatch(1);
            CountDownLatch releaseAnswer = new CountDownLatch(1);
            CountDownLatch stopTrying = new CountDownLatch(1);
            ResearchStopStore stops = stops(pausingMapper(stopTrying, null, false));
            ResearchStopStore answerStops = stops(pausingMapper(answerLocked, releaseAnswer, true));
            ConversationEventStore events = events(jdbc, answerStops);
            var executor = Executors.newFixedThreadPool(2);
            try {
                var answer = executor.submit(() -> save(events, kind, turn, userId));
                assertTrue(answerLocked.await(10, TimeUnit.SECONDS));
                var stop = executor.submit(() -> stops.request("thread", turn));
                assertTrue(stopTrying.await(10, TimeUnit.SECONDS));
                releaseAnswer.countDown();
                answer.get(10, TimeUnit.SECONDS);
                stop.get(10, TimeUnit.SECONDS);
                assertEquals(1, assistantCount(turn));
                assertTrue(stops.requested("thread", turn));
                assertTrue(base.find("thread", userId).isPresent());
                long answerId = jdbc.queryForObject("""
                        SELECT id FROM conversation_event WHERE thread_id = ? AND turn_id = ?
                        AND event_type = 'ASSISTANT_MESSAGE'
                        """, Long.class, "thread", turn);
                assertTrue(base.find("thread", answerId).isPresent());
                long nextUser = base.appendUser("thread", "next-" + kind, "next question");
                var history = base.history("thread", 0, nextUser);
                assertEquals(expectedHistory, history.stream()
                        .map(ConversationEventStore.StoredEvent::id).toList());
                ChatClient.Builder builder = mock(ChatClient.Builder.class);
                when(builder.build()).thenReturn(mock(ChatClient.class));
                WorkingContext context = new WorkingContext(builder, base, 10000, 10000, 1000, 1000, 2);
                String prompt = context.prepare("thread", "next-" + kind, nextUser,
                        "rules", "next question").getContents();
                assertTrue(prompt.contains("earlier question"));
                assertTrue(prompt.contains("earlier answer"));
                assertFalse(prompt.contains("stopped question"));
                assertFalse(prompt.contains("direct answer"));
                assertFalse(prompt.contains("final answer"));
                expectedHistory.add(nextUser);
            }
            finally {
                releaseAnswer.countDown();
                executor.shutdownNow();
            }
        }
    }

    private Object save(ConversationEventStore events, String kind, String turn, long userId) {
        if ("direct".equals(kind)) {
            return events.saveDirectAnswer("thread", turn, userId,
                    new ConversationEventStore.DirectAnswer("DIRECT", "SIMPLE", "direct answer", ""));
        }
        return events.saveFinalAnswer("thread", turn, userId,
                FinalAnswerStoreTest.result("final answer", "SUCCESS"));
    }

    private int assistantCount(String turn) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM conversation_event WHERE thread_id = ? AND turn_id = ?
                  AND event_type = 'ASSISTANT_MESSAGE'
                """, Integer.class, "thread", turn);
    }

    private ResearchStopStore stops(ResearchStopMapper stops) {
        return new ResearchStopStore(stops, new DataSourceTransactionManager(dataSource));
    }

    private ConversationEventStore events(JdbcTemplate template, ResearchStopStore stops) {
        return new ConversationEventStore(MyBatisTestSupport.mapper(template.getDataSource(), ConversationEventMapper.class), mapper, stops);
    }

    private ResearchStopMapper pausingMapper(CountDownLatch entered, CountDownLatch release, boolean afterLock) {
        var delegate = MyBatisTestSupport.mapper(dataSource, ResearchStopMapper.class);
        var intercepted = spy(delegate);
        doAnswer(invocation -> {
            if (!afterLock) entered.countDown();
            List<Long> rows = delegate.lockUserEvents(invocation.getArgument(0), invocation.getArgument(1));
            if (afterLock) entered.countDown();
            if (release != null) {
                try {
                    assertTrue(release.await(10, TimeUnit.SECONDS));
                }
                catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(exception);
                }
            }
            return rows;
        }).when(intercepted).lockUserEvents(anyString(), anyString());
        return intercepted;
    }

    private Connection connection() throws Exception {
        return DriverManager.getConnection(System.getenv("RESEARCH_TEST_PG_URL"),
                System.getenv("RESEARCH_TEST_PG_USER"), System.getenv("RESEARCH_TEST_PG_PASSWORD"));
    }
}
