package com.dataresearch.agent.service;

import com.dataresearch.agent.mapper.VectorDocumentMapper;
import com.dataresearch.agent.mapper.VectorDocumentMapper.KeywordRow;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 结合 PostgreSQL 全文检索与本地分词后的中文关键词匹配。 */
@Service
public final class KeywordDocumentService {

    private final VectorDocumentMapper documents;
    private final ObjectMapper mapper;

    /* 通过此依赖关系，确保 PgVectorStore 先初始化 vector_store，再创建该索引。 */
    @SuppressWarnings("unused")
    private final VectorStore vectorStore;

    public KeywordDocumentService(
            VectorDocumentMapper documents,
            ObjectMapper mapper,
            VectorStore vectorStore) {
        this.documents = documents;
        this.mapper = mapper;
        this.vectorStore = vectorStore;
    }

    @PostConstruct
    void createKeywordIndex() {
        documents.createKeywordIndex();
    }

    public List<VectorDocumentService.SearchHit> search(String query, int topK) {
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("query 不能为空");
        }
        if (topK < 1 || topK > 50) {
            throw new IllegalArgumentException("topK 必须在 1 到 50 之间");
        }

        return documents.keywordSearch(query.strip(), query, keywordTerms(query), topK).stream()
                .map(this::toSearchHit).toList();
    }

    private String keywordTerms(String query) {
        try {
            return mapper.writeValueAsString(KeywordQueryTerms.extract(query));
        }
        catch (JsonProcessingException exception) {
            throw new IllegalStateException("无法序列化关键词查询", exception);
        }
    }

    private VectorDocumentService.SearchHit toSearchHit(KeywordRow row) {
        try {
            Map<String, Object> metadata = mapper.readValue(
                    row.metadata(), new TypeReference<>() {
                    });
            String chunkId = VectorDocumentService.readableId(metadata, row.id());
            String parentId = valueAndRemove(metadata, "parentId");
            String parentTitle = valueAndRemove(metadata, "parentTitle");
            String parentText = valueAndRemove(metadata, "parentText");
            return new VectorDocumentService.SearchHit(
                    chunkId,
                    row.content(),
                    parentId,
                    parentTitle,
                    parentText,
                    metadata,
                    row.score());
        }
        catch (JsonProcessingException exception) {
            throw new IllegalStateException("无法读取向量文档 metadata", exception);
        }
    }

    private String valueAndRemove(Map<String, Object> metadata, String key) {
        return Objects.toString(metadata.remove(key), "");
    }

}
