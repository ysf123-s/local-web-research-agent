package com.dataresearch.agent.controller;

import com.dataresearch.agent.service.ConversationHistoryService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 为前端侧栏提供会话列表和原始问答；读取历史不会触发研究。 */
@RestController
@RequestMapping("/research")
public class ConversationHistoryController {
    private final ConversationHistoryService history;

    public ConversationHistoryController(ConversationHistoryService history) {
        this.history = history;
    }

    /** beforeId 是上一页的游标，用于继续读取更早的会话。 */
    @GetMapping("/threads")
    public ConversationHistoryService.ThreadPage threads(
            @RequestParam(defaultValue = "9223372036854775807") long beforeId,
            @RequestParam(defaultValue = "30") int limit) {
        return history.threads(beforeId, limit);
    }

    /** 按会话编号分页读取消息，包括已经压缩或停止的原始问答。 */
    @GetMapping("/messages")
    public ConversationHistoryService.MessagePage messages(@RequestParam String threadId,
            @RequestParam(defaultValue = "9223372036854775807") long beforeId,
            @RequestParam(defaultValue = "50") int limit) {
        return history.messages(threadId, beforeId, limit);
    }
}
