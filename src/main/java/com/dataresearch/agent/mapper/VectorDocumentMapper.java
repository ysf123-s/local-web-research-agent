package com.dataresearch.agent.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 项目自定义的资料查询；向量写入与语义检索仍交给 Spring AI。 */
@Mapper
public interface VectorDocumentMapper {
    List<String> sourceChunkIds(@Param("sourceId") String sourceId);
    int createKeywordIndex();
    List<KeywordRow> keywordSearch(@Param("queryText") String queryText, @Param("query") String query,
                                   @Param("terms") String terms, @Param("limit") int limit);

    record KeywordRow(String id, String content, String metadata, double score) { }
}
