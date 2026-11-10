import com.dataresearch.agent.service.*;
import com.dataresearch.agent.mapper.VectorDocumentMapper;
import com.dataresearch.agent.support.MyBatisTestSupport;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.*;
import org.springframework.ai.openai.*;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.ai.model.openai.autoconfigure.OpenAiEmbeddingProperties;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore;
import org.springframework.boot.context.properties.bind.*;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.web.client.RestClient;

import java.lang.reflect.Method;
import java.nio.file.*;
import java.security.MessageDigest;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

class RetrievalQualityBench {
    static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();
    static final Path ROOT = Path.of(System.getProperty("user.dir"));
    static final Path OUT = ROOT.resolve("docs/evaluation");
    static final List<String> FILES = List.of("方向确认.md", "数据库表说明.md", "context-strategy.md", "改进路线图.md");
    static final Map<String,Object> REPORT = new LinkedHashMap<>();
    static final List<Map<String,Object>> ROWS = new ArrayList<>();
    static final List<Map<String,Object>> CALLS = new ArrayList<>();
    static final List<String> PRIVATE = new ArrayList<>();
    static String hash(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
    static String redact(String text) {
        for (var secret : PRIVATE) if (secret != null && !secret.isBlank()) text = text.replace(secret,"[REDACTED]");
        return text;
    }
    static void save() {
        try {
            REPORT.put("queries",ROWS); REPORT.put("embedding_api_calls",CALLS);
            Files.writeString(OUT.resolve("retrieval-quality-results.json"),redact(JSON.writerWithDefaultPrettyPrinter().writeValueAsString(REPORT)));
        } catch (Exception error) {throw new IllegalStateException("Cannot save benchmark output",error);}
    }
    static void prepare() throws Exception {
        Method split = VectorDocumentService.class.getDeclaredMethod("splitIntoDocuments",String.class,String.class,String.class);
        split.setAccessible(true);
        var splitter = new VectorDocumentService(null,null);
        var documents = new ArrayList<Map<String,Object>>();
        var sources = new ArrayList<Map<String,Object>>();
        var parents = new LinkedHashMap<String,Map<String,Object>>();
        for (int i=0;i<FILES.size();i++) {
            Path path = ROOT.resolve(FILES.get(i));
            String source = "project-doc-"+(i+1), text = Files.readString(path);
            @SuppressWarnings("unchecked")
            var chunks = (List<Document>) split.invoke(splitter,source,"MARKDOWN",text);
            sources.add(Map.of("source_id",source,"file",FILES.get(i),"sha256",hash(Files.readAllBytes(path)),"characters",text.length()));
            for (var chunk : chunks) {
                documents.add(Map.of("id",chunk.getId(),"text",chunk.getText(),"metadata",chunk.getMetadata()));
                String id = chunk.getMetadata().get("parentId").toString();
                parents.putIfAbsent(id,Map.of("id",id,"title",chunk.getMetadata().get("parentTitle"),"text",chunk.getMetadata().get("parentText"),"source_id",source));
            }
        }
        var fixture = Map.of("sources",sources,"parents",parents.values(),"documents",documents,"splitter","Current production VectorDocumentService.splitIntoDocuments");
        Files.writeString(OUT.resolve("corpus-fixture.json"),JSON.writerWithDefaultPrettyPrinter().writeValueAsString(fixture));
        System.out.println("FIXTURE_PREPARED sources="+sources.size()+" parents="+parents.size()+" chunks="+documents.size());
    }
    static List<HybridRetrievalService.RetrievalHit> denseParents(HybridRetrievalService hybrid,List<VectorDocumentService.SearchHit> dense) throws Exception {
        Method add = HybridRetrievalService.class.getDeclaredMethod("addRankedHits",Map.class,List.class,String.class);
        add.setAccessible(true);
        var merged = new HashMap<String,Object>();
        add.invoke(hybrid,merged,dense,"DENSE");
        var result = new ArrayList<HybridRetrievalService.RetrievalHit>();
        for (Object value : merged.values()) {
            Method convert = value.getClass().getDeclaredMethod("toRetrievalHit"); convert.setAccessible(true);
            result.add((HybridRetrievalService.RetrievalHit)convert.invoke(value));
        }
        result.sort(Comparator.comparingDouble(HybridRetrievalService.RetrievalHit::fusionScore).reversed().thenComparing(HybridRetrievalService.RetrievalHit::parentId));
        return result;
    }
    static int rank(List<HybridRetrievalService.RetrievalHit> hits,Set<String> gold) {
        for (int i=0;i<hits.size();i++) if (gold.contains(hits.get(i).parentId())) return i+1;
        return 0;
    }
    static void run() throws Exception {
        var fixture = JSON.readTree(OUT.resolve("corpus-fixture.json").toFile());
        var dataset = JSON.readTree(OUT.resolve("questions.json").toFile());
        var env = new StandardEnvironment();
        new YamlPropertySourceLoader().load("project",new FileSystemResource(ROOT.resolve("src/main/resources/application.yml"))).forEach(p->env.getPropertySources().addLast(p));
        var binder = new Binder(ConfigurationPropertySources.get(env));
        var properties = binder.bind("spring.ai.openai.embedding",Bindable.of(OpenAiEmbeddingProperties.class)).get();
        PRIVATE.add(properties.getApiKey()); PRIVATE.add(properties.getBaseUrl()); PRIVATE.add(env.getRequiredProperty("spring.datasource.password"));
        REPORT.put("started_at",Instant.now().toString());
        REPORT.put("embedding_model",properties.getOptions().getModel());
        REPORT.put("embedding_metadata_mode",properties.getMetadataMode().toString());
        REPORT.put("fixture_sha256",hash(Files.readAllBytes(OUT.resolve("corpus-fixture.json"))));
        REPORT.put("questions_sha256",hash(Files.readAllBytes(OUT.resolve("questions.json"))));
        REPORT.put("scope","Frozen 15-question custom dataset over four existing project Markdown documents. Live configured embedding API, real PostgreSQL/pgvector and current production splitter, keyword SQL and RRF. Session-local temporary table; no business table writes. Exact cosine scan on this small corpus; production HNSW latency is not measured.");
        REPORT.put("comparison","Same dense top-8 candidates reused. Vector-only baseline uses the production single-channel parent aggregation; hybrid adds keyword top-8 with unchanged RRF k=60. Compare first five parent chapters from both. No model answer generation.");
        REPORT.put("sources",fixture.get("sources")); REPORT.put("corpus_parents",fixture.get("parents").size()); REPORT.put("corpus_chunks",fixture.get("documents").size());
        var sourceHashes = new LinkedHashMap<String,String>();
        for (String file : List.of("src/main/java/com/dataresearch/agent/service/VectorDocumentService.java","src/main/java/com/dataresearch/agent/service/KeywordDocumentService.java","src/main/java/com/dataresearch/agent/service/KeywordQueryTerms.java","src/main/java/com/dataresearch/agent/service/HybridRetrievalService.java","src/main/resources/com/dataresearch/agent/mapper/VectorDocumentMapper.xml")) sourceHashes.put(file,hash(Files.readAllBytes(ROOT.resolve(file))));
        REPORT.put("production_source_sha256",sourceHashes); save();
        var http = new SimpleClientHttpRequestFactory(); http.setConnectTimeout(Duration.ofSeconds(15)); http.setReadTimeout(Duration.ofSeconds(45));
        String proxyValue = System.getenv("HTTPS_PROXY");
        if (proxyValue != null && !proxyValue.isBlank()) {
            var proxy = java.net.URI.create(proxyValue);
            http.setProxy(new java.net.Proxy(java.net.Proxy.Type.HTTP,new java.net.InetSocketAddress(proxy.getHost(),proxy.getPort())));
        }
        REPORT.put("http_transport", proxyValue == null || proxyValue.isBlank() ? "Direct HTTPS" : "Configured HTTPS_PROXY");
        var api = OpenAiApi.builder().baseUrl(properties.getBaseUrl()).apiKey(properties.getApiKey()).embeddingsPath(properties.getEmbeddingsPath()).restClientBuilder(RestClient.builder().requestFactory(http)).build();
        var embeddings = new OpenAiEmbeddingModel(api,properties.getMetadataMode(),properties.getOptions(),RetryTemplate.builder().maxAttempts(1).build()) {
            @Override public EmbeddingResponse call(EmbeddingRequest request) {
                long start=System.nanoTime();
                var call=new LinkedHashMap<String,Object>(); call.put("inputs",request.getInstructions()); call.put("started_at",Instant.now().toString());
                try {
                    var response=super.call(request); call.put("success",true); call.put("response",response); return response;
                } catch(RuntimeException error) {call.put("success",false);call.put("error",redact(error.toString()));throw error;}
                finally {call.put("elapsed_ms",(System.nanoTime()-start)/1e6);CALLS.add(call);save();}
            }
        };
        int dimensions=embeddings.dimensions(); REPORT.put("dimensions",dimensions); save();
        System.out.println("EMBEDDING_PROBE_OK dimensions="+dimensions);
        try (Connection connection=DriverManager.getConnection(env.getRequiredProperty("spring.datasource.url"),env.getRequiredProperty("spring.datasource.username"),env.getRequiredProperty("spring.datasource.password"))) {
            var source = new SingleConnectionDataSource(connection,true); var jdbc=new JdbcTemplate(source);
            jdbc.execute("SET statement_timeout='10s'");
            jdbc.execute("CREATE TEMP TABLE vector_store (id UUID PRIMARY KEY, content TEXT, metadata JSON, embedding vector("+dimensions+"))");
            if (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT relnamespace=pg_my_temp_schema() FROM pg_class WHERE oid='vector_store'::regclass",Boolean.class))) throw new IllegalStateException("Benchmark target must be a session-local temporary table");
            var store=PgVectorStore.builder(jdbc,embeddings).schemaName("pg_temp").vectorTableName("vector_store").dimensions(dimensions).distanceType(PgVectorStore.PgDistanceType.COSINE_DISTANCE).indexType(PgVectorStore.PgIndexType.NONE).initializeSchema(false).vectorTableValidationsEnabled(false).build();
            var documents=new ArrayList<Document>();
            for (var d : fixture.get("documents")) documents.add(new Document(d.get("id").asText(),d.get("text").asText(),JSON.convertValue(d.get("metadata"),new TypeReference<Map<String,Object>>(){})));
            for (int i=0;i<documents.size();i+=4) {
                store.add(documents.subList(i,Math.min(i+4,documents.size())));
                System.out.println("INDEXED chunks="+Math.min(i+4,documents.size())+"/"+documents.size());
            }
            var vectorSnapshot=jdbc.queryForList("SELECT id::text,content,metadata::text,embedding::text FROM vector_store ORDER BY id");
            Files.writeString(OUT.resolve("indexed-vectors.json"),JSON.writerWithDefaultPrettyPrinter().writeValueAsString(vectorSnapshot));
            var mapper=MyBatisTestSupport.mapper(source,VectorDocumentMapper.class);
            var lastDense=new AtomicReference<List<VectorDocumentService.SearchHit>>();
            var dense=new VectorDocumentService(store,mapper) {
                @Override public List<SearchHit> search(String query,int topK) {var hits=super.search(query,topK);lastDense.set(hits);return hits;}
            };
            var keyword=new KeywordDocumentService(mapper,JSON,store);
            var hybrid=new HybridRetrievalService(dense,keyword,8,8,6);
            for (var question : dataset.get("questions")) {
                var row=new LinkedHashMap<String,Object>();
                String query=question.get("query").asText();
                row.put("id",question.get("id").asText());row.put("category",question.get("category").asText());row.put("query",query);row.put("gold_parent_ids",question.get("gold_parent_ids"));
                var gold=new HashSet<String>();question.get("gold_parent_ids").forEach(n->gold.add(n.asText()));
                long start=System.nanoTime(); lastDense.set(null);
                try {
                    var mixed=hybrid.search(query);
                    if (mixed.degraded() || lastDense.get()==null) throw new IllegalStateException("Retrieval channel failure: "+mixed.errorSummary());
                    var vectorOnly=denseParents(hybrid,lastDense.get());
                    var keywordOnly=keyword.search(query,8);
                    int vr=rank(vectorOnly,gold),hr=rank(mixed.hits(),gold);
                    row.put("valid",true);row.put("vector_rank",vr);row.put("hybrid_rank",hr);
                    row.put("vector_hit_at_5",vr>0&&vr<=5);row.put("hybrid_hit_at_5",hr>0&&hr<=5);
                    row.put("dense_candidates",lastDense.get());row.put("keyword_candidates",keywordOnly);
                    row.put("vector_parent_ranking",vectorOnly);row.put("hybrid_parent_ranking",mixed.hits());
                } catch(Exception error) {row.put("valid",false);row.put("error",redact(error.toString()));}
                row.put("elapsed_ms",(System.nanoTime()-start)/1e6);ROWS.add(row);save();
                System.out.println("QUESTION_END id="+row.get("id")+" valid="+row.get("valid")+" vector="+row.get("vector_hit_at_5")+" hybrid="+row.get("hybrid_hit_at_5"));
            }
        }
        REPORT.put("completed",true);REPORT.put("finished_at",Instant.now().toString());save();
        System.out.println("EVALUATION_FINISHED questions="+ROWS.size());
    }
    public static void main(String[] args) throws Exception {
        ((ch.qos.logback.classic.Logger)org.slf4j.LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME)).setLevel(ch.qos.logback.classic.Level.ERROR);
        if (args.length>0&&args[0].equals("prepare")) {prepare();return;}
        try {run();} catch(Exception error) {
            REPORT.put("completed",false);REPORT.put("fatal_error",redact(error.toString()));save();
            System.out.println("EVALUATION_FAILED type="+error.getClass().getSimpleName()+" details_saved=true");System.exit(1);
        }
    }
}
