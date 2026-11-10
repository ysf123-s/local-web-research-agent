package com.dataresearch.agent.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import com.dataresearch.agent.service.ResearchTaskProgressStore.Limits;

/** 任务进度与预算统计；进度 JSON 的业务结构由 ResearchTaskProgressStore 管理。 */
@Mapper
public interface ResearchTaskProgressMapper {
    List<String> find(@Param("threadId") String threadId, @Param("turnId") String turnId,
                      @Param("phase") String phase);
    int save(@Param("threadId") String threadId, @Param("turnId") String turnId,
             @Param("phase") String phase, @Param("payload") String payload);
    List<ToolCallRow> calls(@Param("threadId") String threadId, @Param("turnId") String turnId);
    List<ProgressRow> phases(@Param("threadId") String threadId, @Param("turnId") String turnId);
    List<Limits> initialLimits(@Param("threadId") String threadId, @Param("turnId") String turnId);

    record ToolCallRow(String taskId, String toolName, int calls) { }
    record ProgressRow(String phase, String payload) { }
}
