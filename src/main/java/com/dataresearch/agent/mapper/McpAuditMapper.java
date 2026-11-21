package com.dataresearch.agent.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** MCP 工具调用审计记录，只追加。 */
@Mapper
public interface McpAuditMapper {
    int insert(@Param("clientId") String clientId, @Param("tool") String tool, @Param("arguments") String arguments,
               @Param("outcome") String outcome, @Param("durationMillis") long durationMillis,
               @Param("error") String error);
}