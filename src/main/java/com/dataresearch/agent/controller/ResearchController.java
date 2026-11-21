package com.dataresearch.agent.controller;

import com.alibaba.cloud.ai.graph.CompiledGraph;
import com.dataresearch.agent.context.ConversationEventStore;
import com.dataresearch.agent.context.WorkingContext;
import com.dataresearch.agent.service.ResearchEventStream;
import com.dataresearch.agent.service.ResearchRunGuard;
import com.dataresearch.agent.service.ResearchService;
import com.dataresearch.agent.service.ResearchStopStore;
import com.dataresearch.agent.service.ResearchTaskProgressStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Map;

/** 接收问题并管理运行状态；具体逻辑在 ResearchService，研究步骤交给 researchGraph 执行。 */
@RestController
@RequestMapping("/research")
public class ResearchController {

    private final ResearchService research;
    private final ResearchEventStream eventStream;

    public ResearchController(CompiledGraph researchGraph, ConversationEventStore eventStore) {
        this(researchGraph, eventStore, null, null, null);
    }

    public ResearchController(CompiledGraph researchGraph, ConversationEventStore eventStore,
            ResearchRunGuard guard, ResearchTaskProgressStore progressStore) {
        this(researchGraph, eventStore, guard, progressStore, null);
    }

    public ResearchController(CompiledGraph researchGraph, ConversationEventStore eventStore,
            ResearchRunGuard guard, ResearchTaskProgressStore progressStore, ResearchStopStore stopStore) {
        this(researchGraph, eventStore, guard, progressStore, stopStore, null);
    }

    public ResearchController(CompiledGraph researchGraph, ConversationEventStore eventStore,
            ResearchRunGuard guard, ResearchTaskProgressStore progressStore, ResearchStopStore stopStore,
            WorkingContext workingContext) {
        this(researchGraph, eventStore, guard, progressStore, stopStore, workingContext, null);
    }

    public ResearchController(CompiledGraph researchGraph, ConversationEventStore eventStore,
            ResearchRunGuard guard, ResearchTaskProgressStore progressStore, ResearchStopStore stopStore,
            WorkingContext workingContext, ResearchEventStream eventStream) {
        this(new ResearchService(researchGraph, eventStore, guard, progressStore, stopStore, workingContext),
                eventStream);
    }

    @Autowired
    public ResearchController(ResearchService research, ResearchEventStream eventStream) {
        this.research = research;
        this.eventStream = eventStream;
    }

    @GetMapping("/ask")
    public Map<String, Object> ask(
            @RequestParam String question,
            @RequestParam(defaultValue = "default") String threadId) {
        return research.ask(question, threadId);
    }

    /** 查询运行状态和保存点，供前端轮询，不重新执行研究。 */
    @GetMapping("/status")
    public Map<String, Object> status(@RequestParam(defaultValue = "default") String threadId,
            @RequestParam(defaultValue = "") String turnId) {
        return research.status(threadId, turnId);
    }

    /**
     * 用 SSE 推送本轮进度：先补发已保存的事件，再推送新事件，结束时发送 end。
     * 事件编号即游标；浏览器重连时自带 Last-Event-ID，也可用 after 参数指定。
     */
    @GetMapping(path = "/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> events(@RequestParam(defaultValue = "default") String threadId,
            @RequestParam String turnId,
            @RequestParam(defaultValue = "0") long after,
            @RequestHeader(value = "Last-Event-ID", required = false) String lastEventId) {
        if (eventStream == null) throw new ResponseStatusException(HttpStatus.NOT_IMPLEMENTED, "未启用进度推送");
        if (turnId.isBlank()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "需要指定 turnId");
        long cursor = Math.max(Math.max(0, after), cursor(lastEventId));
        SseEmitter emitter = eventStream.open(threadId, turnId, cursor, () -> research.status(threadId, turnId));
        // no-transform：Next.js 代理的 gzip 遇到该标记不压缩，事件不会被攒在缓冲区里。
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-cache, no-transform")
                .header("X-Accel-Buffering", "no")
                .contentType(MediaType.TEXT_EVENT_STREAM)
                .body(emitter);
    }

    static long cursor(String lastEventId) {
        if (lastEventId == null || !lastEventId.trim().matches("\\d{1,18}")) return 0;
        return Long.parseLong(lastEventId.trim());
    }

    /** 登记停止请求；执行中的节点和任务在检查到标记后终止本轮。 */
    @PostMapping("/stop")
    public Map<String, Object> stop(@RequestParam(defaultValue = "default") String threadId,
            @RequestParam String turnId) {
        return research.stop(threadId, turnId);
    }

    /** 从原轮保存点继续执行，沿用原问题，不追加一条新的用户消息。 */
    @PostMapping("/resume")
    public Map<String, Object> resume(@RequestParam(defaultValue = "default") String threadId,
            @RequestParam String turnId) {
        return research.resume(threadId, turnId);
    }
}