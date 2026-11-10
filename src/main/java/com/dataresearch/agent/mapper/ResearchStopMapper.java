package com.dataresearch.agent.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 停止标记和用户事件行锁；调用时沿用 ResearchStopStore 的 Spring 事务。 */
@Mapper
public interface ResearchStopMapper {
    List<Long> lockUserEvents(@Param("threadId") String threadId, @Param("turnId") String turnId);
    int request(@Param("threadId") String threadId, @Param("turnId") String turnId);
    boolean requested(@Param("threadId") String threadId, @Param("turnId") String turnId);
}
