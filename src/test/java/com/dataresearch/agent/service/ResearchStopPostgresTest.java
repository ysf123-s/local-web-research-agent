package com.dataresearch.agent.service;

import com.dataresearch.agent.mapper.ResearchStopMapper;
import com.dataresearch.agent.support.MyBatisTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "RESEARCH_TEST_PG_URL", matches = ".+")
class ResearchStopPostgresTest {
    private String schema;

    @BeforeEach
    void createSchema() throws Exception {
        schema = "research_stop_test_" + UUID.randomUUID().toString().replace("-", "");
        try (Connection connection = connection()) {
            connection.createStatement().execute("CREATE SCHEMA " + schema);
            connection.setSchema(schema);
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/schema.sql"));
        }
    }

    @AfterEach
    void removeSchema() throws Exception {
        if (schema == null) return;
        try (Connection connection = connection()) {
            connection.createStatement().execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
    }

    @Test
    void stopPersistsAcrossStoreInstancesAndIsScopedToOneTurn() {
        ResearchStopStore first = store();
        assertThrows(IllegalArgumentException.class, () -> first.request("thread", "missing"));
        new JdbcTemplate(dataSource()).update("""
                INSERT INTO conversation_event (thread_id, turn_id, event_type, payload)
                VALUES ('thread', 'old', 'USER_MESSAGE', '{"text":"question"}'::jsonb)
                """);
        assertFalse(first.requested("thread", "old"));
        first.request("thread", "old");
        first.request("thread", "old");
        ResearchStopStore rebuilt = store();
        assertTrue(rebuilt.requested("thread", "old"));
        assertFalse(rebuilt.requested("thread", "new"));
        assertFalse(rebuilt.requested("other", "old"));
        assertThrows(ResearchStopStore.Stopped.class, () -> rebuilt.check("thread", "old"));
        assertDoesNotThrow(() -> rebuilt.check("thread", "new"));
        assertEquals(1, new JdbcTemplate(dataSource()).queryForObject(
                "SELECT count(*) FROM research_turn_stop", Integer.class));
    }

    private ResearchStopStore store() {
        PGSimpleDataSource source = dataSource();
        return new ResearchStopStore(MyBatisTestSupport.mapper(source, ResearchStopMapper.class), new DataSourceTransactionManager(source));
    }

    private PGSimpleDataSource dataSource() {
        PGSimpleDataSource source = new PGSimpleDataSource();
        source.setURL(System.getenv("RESEARCH_TEST_PG_URL"));
        source.setUser(System.getenv("RESEARCH_TEST_PG_USER"));
        source.setPassword(System.getenv("RESEARCH_TEST_PG_PASSWORD"));
        source.setCurrentSchema(schema);
        return source;
    }

    private Connection connection() throws Exception {
        return DriverManager.getConnection(System.getenv("RESEARCH_TEST_PG_URL"),
                System.getenv("RESEARCH_TEST_PG_USER"), System.getenv("RESEARCH_TEST_PG_PASSWORD"));
    }
}
