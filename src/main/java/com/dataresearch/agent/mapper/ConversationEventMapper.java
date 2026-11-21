package com.dataresearch.agent.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.time.OffsetDateTime;

/** 会话事件和聊天历史查询；接口实现由 MyBatis 自动生成，SQL 位于同名 XML。 */
@Mapper
public interface ConversationEventMapper {
    List<EventRow> latestUser(@Param("threadId") String threadId, @Param("turnId") String turnId);
    List<EventRow> findAnswers(@Param("threadId") String threadId, @Param("turnId") String turnId);
    List<EventRow> insertDirectAnswer(@Param("threadId") String threadId, @Param("turnId") String turnId,
                                    @Param("payload") String payload);
    List<EventRow> insertFinalAnswer(@Param("threadId") String threadId, @Param("turnId") String turnId,
                                   @Param("payload") String payload);
    Long append(@Param("threadId") String threadId, @Param("turnId") String turnId,
                @Param("eventType") String eventType, @Param("callId") String callId,
                @Param("payload") String payload);
    List<EventRow> find(@Param("threadId") String threadId, @Param("id") long id);
    List<TurnEventRow> turnEvents(@Param("threadId") String threadId, @Param("turnId") String turnId,
                                  @Param("afterId") long afterId, @Param("limit") int limit);
    List<EventRow> latestCompaction(@Param("threadId") String threadId,
                                   @Param("beforeEventId") long beforeEventId,
                                   @Param("currentTurnId") String currentTurnId);
    List<EventRow> history(@Param("threadId") String threadId, @Param("afterEventId") long afterEventId,
                          @Param("beforeEventId") long beforeEventId);
    List<ThreadRow> threads(@Param("beforeId") long beforeId, @Param("limit") int limit);
    boolean threadExists(@Param("threadId") String threadId);
    List<MessageRow> messages(@Param("threadId") String threadId, @Param("beforeId") long beforeId,
                              @Param("limit") int limit);

    // 这里只接收数据库原始列，JSON 解析和业务校验仍由服务负责。

    /**
     *
     * @param id        这条事件在数据库中的编号
     * @param turnId    所属对话轮次的编号，同一轮的多条事件共用它
     * @param eventType 事件类型，目前用字符串接收
     * @param callId    调用编号，用于关联同一次工具或模型调用的请求与结果
     * @param payload   事件的具体内容，以 JSON 字符串接收
     */
    record EventRow(long id, String turnId, String eventType, String callId, String payload) { }
    record TurnEventRow(long id, String eventType, String callId, String payload, OffsetDateTime createdAt) { }
    record ThreadRow(String threadId, String title, OffsetDateTime updatedAt, long messageCount,
                     long lastMessageId) { }
    record MessageRow(long id, String turnId, String eventType, String payload,
                      OffsetDateTime createdAt, boolean stopped) { }
}
