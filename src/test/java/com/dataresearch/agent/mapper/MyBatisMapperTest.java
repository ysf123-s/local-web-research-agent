package com.dataresearch.agent.mapper;

import com.dataresearch.agent.config.MyBatisConfig;
import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.service.ConversationHistoryService;
import com.dataresearch.agent.service.ResearchStopStore;
import com.dataresearch.agent.service.ResearchTaskProgressStore;
import com.dataresearch.agent.support.MyBatisTestSupport;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.ibatis.session.LocalCacheScope;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.boot.autoconfigure.MybatisAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurationPackages;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 执行真实 MyBatis 和 Mapper XML；JDBC 使用受控结果，验证绑定、映射和 Spring 事务。 */
class MyBatisMapperTest {
    @Configuration
    @Import({MybatisAutoConfiguration.class, MyBatisConfig.class})
    static class MapperApplication { }

    @Test
    void bootDiscoversMappersAndTheirXmlWithoutOpeningDatabaseConnections() {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.registerBean("dataSource", DataSource.class, () -> mock(DataSource.class));
            AutoConfigurationPackages.register(context, "com.dataresearch.agent.mapper");
            context.register(MapperApplication.class);
            context.refresh();
            assertNotNull(context.getBean(SqlSessionTemplate.class),
                    java.util.Arrays.toString(context.getBeanDefinitionNames()));
            for (Class<?> type : List.of(ConversationEventMapper.class, ResearchStopMapper.class,
                    ResearchTaskProgressMapper.class, VectorDocumentMapper.class)) {
                assertNotNull(context.getBean(type));
            }
            var configuration = context.getBean(SqlSessionTemplate.class).getConfiguration();
            assertEquals(LocalCacheScope.STATEMENT, configuration.getLocalCacheScope());
            for (String name : List.of("append", "insertDirectAnswer", "insertFinalAnswer")) {
                var statement = configuration.getMappedStatement(ConversationEventMapper.class.getName() + "." + name);
                assertTrue(statement.isDirtySelect(), "INSERT RETURNING 必须标记数据变更");
                assertTrue(statement.isFlushCacheRequired());
                assertFalse(statement.isUseCache());
            }
            assertTrue(configuration.hasStatement(VectorDocumentMapper.class.getName() + ".keywordSearch"));
            verifyNoInteractions(context.getBean(DataSource.class));
        }
    }

    @Test
    void appendBindsJsonAndNullableCallIdAndMapsTheReturnedDatabaseId() throws Exception {
        var jdbc = new JdbcFixture(sql -> List.of(row("id", 101L)));
        var events = new ConversationEventStore(jdbc.mapper(ConversationEventMapper.class), new ObjectMapper());
        assertEquals(101L, events.appendUser("thread", "turn", "问题"));
        assertEquals(1, jdbc.queries.size());
        var query = jdbc.queries.get(0);
        assertTrue(query.sql().contains("RETURNING id"));
        assertEquals("thread", query.parameters().get(1));
        assertEquals("turn", query.parameters().get(2));
        assertEquals("USER_MESSAGE", query.parameters().get(3));
        assertNull(query.parameters().get(4));
        assertEquals("问题", new ObjectMapper().readTree((String) query.parameters().get(5)).path("text").asText());
    }

    @Test
    void constructorMappingsPreserveJsonTimestampsCountsAndNullColumns() throws Exception {
        OffsetDateTime time = OffsetDateTime.parse("2026-10-07T10:00:00+08:00");
        var jdbc = new JdbcFixture(sql -> {
            if (sql.contains("WITH threads AS")) return List.of(row("thread_id", "thread", "title", "第一问",
                    "updated_at", time, "message_count", 2L, "last_message_id", 99L));
            if (sql.contains("AS stopped")) return List.of(row("id", 99L, "turn_id", "turn",
                    "event_type", "USER_MESSAGE", "payload", "{\"text\":\"第一问\"}", "created_at", time, "stopped", true));
            if (sql.contains("AS tool_limit")) return List.of(row("tool_limit", 5, "retry_limit", 2));
            if (sql.contains("GROUP BY task_id")) return List.of(row("task_id", "task", "tool_name", "ai_web_search", "calls", 3));
            if (sql.contains("ORDER BY phase")) return List.of(row("phase", "INITIAL", "payload", "{}"));
            if (sql.contains("WITH query_input AS")) return List.of(row("id", "uuid", "content", "正文", "metadata", "{}", "keyword_score", 0.75));
            return List.of(row("id", 90L, "turn_id", "turn", "event_type", "COMPACTION", "call_id", null,
                    "payload", "{\"summary\":\"历史摘要\",\"coveredThroughId\":80}"));
        });
        var events = jdbc.mapper(ConversationEventMapper.class);
        var store = new ConversationEventStore(events, new ObjectMapper());
        assertEquals(new ConversationEventStore.Compaction("历史摘要", 80),
                store.latestCompaction("thread", "turn", 100).orElseThrow());
        var history = new ConversationHistoryService(events, new ObjectMapper());
        var thread = history.threads(Long.MAX_VALUE, 1).items().get(0);
        assertEquals("2026-10-07T02:00:00Z", thread.updatedAt());
        assertEquals(2, thread.messageCount());
        assertEquals("99", thread.lastMessageId());
        var message = events.messages("thread", 100, 2).get(0);
        assertEquals(time, message.createdAt());
        assertTrue(message.stopped());
        var progress = jdbc.mapper(ResearchTaskProgressMapper.class);
        assertEquals(new ResearchTaskProgressStore.Limits(5, 2), progress.initialLimits("thread", "turn").get(0));
        assertEquals(3, progress.calls("thread", "turn").get(0).calls());
        assertEquals("{}", progress.phases("thread", "turn").get(0).payload());
        assertEquals(0.75, jdbc.mapper(VectorDocumentMapper.class).keywordSearch("词", "词", "[]", 2).get(0).score());
    }

    @Test
    void repeatedStopQueriesSeeNewValuesWithinTheSameSpringTransaction() throws Exception {
        var stopped = new AtomicBoolean();
        var jdbc = new JdbcFixture(sql -> List.of(row("exists", stopped.get())));
        var stops = jdbc.mapper(ResearchStopMapper.class);
        new TransactionTemplate(new DataSourceTransactionManager(jdbc.source)).executeWithoutResult(status -> {
            assertFalse(stops.requested("thread", "turn"));
            stopped.set(true);
            assertTrue(stops.requested("thread", "turn"));
        });
        assertEquals(2, jdbc.queries.size());
        verify(jdbc.source, times(1)).getConnection();
        verify(jdbc.connection).commit();
    }

    @Test
    void stoppingAndAnswerCommitShareTheUserRowLockAndRollbackOnStop() throws Exception {
        for (boolean stopped : List.of(false, true)) {
            var jdbc = new JdbcFixture(sql -> sql.contains("FOR UPDATE")
                    ? List.of(row("id", 7L)) : sql.contains("SELECT EXISTS")
                    ? List.of(row("exists", stopped)) : List.of(row("id", 8L)));
            var sessions = MyBatisTestSupport.sessions(jdbc.source, ResearchStopMapper.class, ConversationEventMapper.class);
            var stops = new ResearchStopStore(sessions.getMapper(ResearchStopMapper.class),
                    new DataSourceTransactionManager(jdbc.source));
            var events = sessions.getMapper(ConversationEventMapper.class);
            if (stopped) {
                assertThrows(ResearchStopStore.Stopped.class, () -> stops.commitAnswer("thread", "turn", 7,
                        () -> events.append("thread", "turn", "ASSISTANT_MESSAGE", null, "{}")));
                verify(jdbc.connection).rollback();
                assertEquals(2, jdbc.queries.size());
            } else {
                assertEquals(8L, stops.commitAnswer("thread", "turn", 7,
                        () -> events.append("thread", "turn", "ASSISTANT_MESSAGE", null, "{}")));
                verify(jdbc.connection).commit();
                assertEquals(3, jdbc.queries.size());
            }
            assertTrue(jdbc.queries.get(0).sql().contains("FOR UPDATE"));
            verify(jdbc.source, times(1)).getConnection();
        }
    }

    private record Query(String sql, Map<Integer, Object> parameters) { }

    private static Map<String, Object> row(Object... values) {
        Map<String, Object> row = new LinkedHashMap<>();
        for (int i = 0; i < values.length; i += 2) row.put((String) values[i], values[i + 1]);
        return row;
    }

    private static final class JdbcFixture {
        final DataSource source = mock(DataSource.class);
        final Connection connection = mock(Connection.class);
        final List<Query> queries = new ArrayList<>();

        JdbcFixture(Function<String, List<Map<String, Object>>> results) throws Exception {
            when(source.getConnection()).thenReturn(connection);
            when(connection.getAutoCommit()).thenReturn(true);
            when(connection.getTransactionIsolation()).thenReturn(Connection.TRANSACTION_READ_COMMITTED);
            DatabaseMetaData database = mock(DatabaseMetaData.class);
            when(connection.getMetaData()).thenReturn(database);
            when(database.getDatabaseProductName()).thenReturn("PostgreSQL");
            when(connection.prepareStatement(anyString())).thenAnswer(call -> {
                String sql = call.getArgument(0);
                Map<Integer, Object> parameters = new LinkedHashMap<>();
                queries.add(new Query(sql, parameters));
                PreparedStatement statement = mock(PreparedStatement.class);
                doAnswer(binding -> { parameters.put(binding.getArgument(0), binding.getArgument(1)); return null; })
                        .when(statement).setString(anyInt(), nullable(String.class));
                doAnswer(binding -> { parameters.put(binding.getArgument(0), binding.getArgument(1)); return null; })
                        .when(statement).setLong(anyInt(), anyLong());
                doAnswer(binding -> { parameters.put(binding.getArgument(0), binding.getArgument(1)); return null; })
                        .when(statement).setInt(anyInt(), anyInt());
                doAnswer(binding -> { parameters.put(binding.getArgument(0), null); return null; })
                        .when(statement).setNull(anyInt(), anyInt());
                when(statement.execute()).thenReturn(true);
                when(statement.getUpdateCount()).thenReturn(-1);
                ResultSet rows = resultSet(results.apply(sql));
                when(statement.getResultSet()).thenReturn(rows);
                return statement;
            });
        }

        <T> T mapper(Class<T> type) { return MyBatisTestSupport.mapper(source, type); }

        private static ResultSet resultSet(List<Map<String, Object>> rows) throws Exception {
            ResultSet result = mock(ResultSet.class);
            ResultSetMetaData metadata = mock(ResultSetMetaData.class);
            when(result.getMetaData()).thenReturn(metadata);
            List<String> columns = rows.isEmpty() ? List.of("id") : List.copyOf(rows.get(0).keySet());
            when(metadata.getColumnCount()).thenReturn(columns.size());
            for (int i = 0; i < columns.size(); i++) {
                when(metadata.getColumnLabel(i + 1)).thenReturn(columns.get(i));
                when(metadata.getColumnName(i + 1)).thenReturn(columns.get(i));
                when(metadata.getColumnType(i + 1)).thenReturn(Types.VARCHAR);
                when(metadata.getColumnClassName(i + 1)).thenReturn(String.class.getName());
            }
            AtomicInteger index = new AtomicInteger(-1);
            AtomicBoolean wasNull = new AtomicBoolean();
            when(result.next()).thenAnswer(call -> index.incrementAndGet() < rows.size());
            when(result.wasNull()).thenAnswer(call -> wasNull.get());
            Function<Object, Object> value = key -> {
                String column = key instanceof Integer number ? columns.get(number - 1) : (String) key;
                Object item = rows.get(index.get()).get(column);
                wasNull.set(item == null);
                return item;
            };
            when(result.getString(anyString())).thenAnswer(call -> (String) value.apply(call.getArgument(0)));
            when(result.getString(anyInt())).thenAnswer(call -> (String) value.apply(call.getArgument(0)));
            when(result.getLong(anyString())).thenAnswer(call -> ((Number) value.apply(call.getArgument(0))).longValue());
            when(result.getLong(anyInt())).thenAnswer(call -> ((Number) value.apply(call.getArgument(0))).longValue());
            when(result.getInt(anyString())).thenAnswer(call -> ((Number) value.apply(call.getArgument(0))).intValue());
            when(result.getDouble(anyString())).thenAnswer(call -> ((Number) value.apply(call.getArgument(0))).doubleValue());
            when(result.getBoolean(anyString())).thenAnswer(call -> (Boolean) value.apply(call.getArgument(0)));
            when(result.getBoolean(anyInt())).thenAnswer(call -> (Boolean) value.apply(call.getArgument(0)));
            when(result.getObject(anyString(), eq(OffsetDateTime.class))).thenAnswer(call -> value.apply(call.getArgument(0)));
            return result;
        }
    }
}
