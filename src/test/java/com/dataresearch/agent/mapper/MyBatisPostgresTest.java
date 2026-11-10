package com.dataresearch.agent.mapper;

import com.dataresearch.agent.Node.ResearchPlanNode.ResearchTask;
import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.service.KeywordDocumentService;
import com.dataresearch.agent.service.ResearchTaskProgressStore;
import com.dataresearch.agent.support.MyBatisTestSupport;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/** 仅在显式配置测试数据库时运行，所有数据写入本测试创建的临时 schema。 */
@EnabledIfEnvironmentVariable(named = "RESEARCH_TEST_PG_URL", matches = ".+")
class MyBatisPostgresTest {
    private String schema;
    private PGSimpleDataSource source;
    private JdbcTemplate jdbc;
    private final ObjectMapper json = new ObjectMapper();

    @BeforeEach
    void createSchema() throws Exception {
        schema = "mybatis_test_" + UUID.randomUUID().toString().replace("-", "");
        try (Connection connection = connection()) {
            connection.createStatement().execute("CREATE SCHEMA " + schema);
            connection.setSchema(schema);
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/schema.sql"));
        }
        source = new PGSimpleDataSource();
        source.setURL(System.getenv("RESEARCH_TEST_PG_URL"));
        source.setUser(System.getenv("RESEARCH_TEST_PG_USER"));
        source.setPassword(System.getenv("RESEARCH_TEST_PG_PASSWORD"));
        source.setCurrentSchema(schema);
        jdbc = new JdbcTemplate(source);
    }

    @AfterEach
    void removeSchema() throws Exception {
        if (schema == null) return;
        try (Connection connection = connection()) {
            connection.createStatement().execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
    }

    @Test
    void progressJsonUpsertsAndToolBudgetsSurviveNewMapperInstances() {
        var store = new ResearchTaskProgressStore(MyBatisTestSupport.mapper(source, ResearchTaskProgressMapper.class), json);
        var tasks = List.of(new ResearchTask("a", "研究问题", "WEB", List.of(), "找到来源"));
        var progress = store.open("thread", "turn", "INITIAL", tasks, List.of(), List.of(), 5, 2);
        progress.queries().put("a", "独立查询");
        progress.retriesStarted().add("a");
        store.save("thread", "turn", "INITIAL", progress);
        var rebuilt = new ResearchTaskProgressStore(MyBatisTestSupport.mapper(source, ResearchTaskProgressMapper.class), json);
        assertEquals(progress, rebuilt.open("thread", "turn", "INITIAL", tasks, List.of(), List.of(), 99, 99));
        assertEquals(new ResearchTaskProgressStore.Limits(5, 2), rebuilt.initialLimits("thread", "turn").orElseThrow());
        var events = new ConversationEventStore(MyBatisTestSupport.mapper(source, ConversationEventMapper.class), json);
        events.appendToolCall("thread", "turn", "one", "local_hybrid_retrieval", Map.of("taskId", "a"));
        events.appendToolCall("thread", "turn", "two", "ai_web_search", Map.of("taskId", "a"));
        events.appendToolCall("thread", "turn", "legacy", "ai_web_search", Map.of());
        assertEquals(3, rebuilt.calls("thread", "turn").total());
        assertEquals(new ResearchTaskProgressStore.Counts(1, 1, 0), rebuilt.calls("thread", "turn").tasks().get("a"));
        assertEquals(3, rebuilt.status("thread", "turn").get("tool_call_count"));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM research_task_progress", Integer.class));
    }

    @Test
    void keywordQueriesPreserveMetadataAndSourceChunkLookup() throws Exception {
        // 关键词 SQL 只用这三个列，不需要生成 Embedding 或安装向量扩展。
        jdbc.execute("CREATE TABLE vector_store (id UUID PRIMARY KEY, content TEXT, metadata JSON)");
        String id = UUID.randomUUID().toString();
        String metadata = json.writeValueAsString(Map.of("sourceId", "doc", "chunkId", "doc:child:0",
                "parentId", "doc:parent:0", "parentTitle", "Java 教程", "parentText", "完整章节"));
        jdbc.update("INSERT INTO vector_store VALUES (?::uuid, ?, ?::json)", id, "Java interface example", metadata);
        var documents = MyBatisTestSupport.mapper(source, VectorDocumentMapper.class);
        documents.createKeywordIndex();
        assertEquals(List.of(id), documents.sourceChunkIds("doc"));
        assertTrue(documents.sourceChunkIds("other").isEmpty());
        var service = new KeywordDocumentService(documents, json, mock(VectorStore.class));
        var hit = service.search("Java", 1).get(0);
        assertEquals("doc:child:0", hit.id());
        assertEquals("doc:parent:0", hit.parentId());
        assertEquals("完整章节", hit.parentText());
        assertTrue(hit.score() > 0);
        assertFalse(hit.metadata().containsKey("parentText"));
    }

    private Connection connection() throws Exception {
        return DriverManager.getConnection(System.getenv("RESEARCH_TEST_PG_URL"),
                System.getenv("RESEARCH_TEST_PG_USER"), System.getenv("RESEARCH_TEST_PG_PASSWORD"));
    }
}
