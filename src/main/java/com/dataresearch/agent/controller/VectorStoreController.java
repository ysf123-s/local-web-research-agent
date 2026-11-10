package com.dataresearch.agent.controller;

import com.dataresearch.agent.service.VectorDocumentService;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/research/sources")
public class VectorStoreController {

    private final VectorDocumentService vectorDocumentService;

    public VectorStoreController(VectorDocumentService vectorDocumentService) {
        this.vectorDocumentService = vectorDocumentService;
    }

    /** 接收资料原文；后端完成分片和向量化，返回实际写入的片段数量。 */
    @PostMapping(consumes = MediaType.TEXT_PLAIN_VALUE)
    public Map<String, Object> index(
            // 原始数据的 ID
            @RequestParam String sourceId,
            // 数据来源类型，例如 LOCAL、WEB
            @RequestParam(defaultValue = "LOCAL") String sourceType,
            // 原始全文
            @RequestBody String content) {
        int chunkCount = vectorDocumentService.index(sourceId, sourceType, content);
        return Map.of("sourceId", sourceId, "chunkCount", chunkCount);
    }

    /** 按问题的语义检索资料，最多返回 topK 个相近片段。 */
    @GetMapping("/search")
    public List<VectorDocumentService.SearchHit> search(
            @RequestParam String query,
            @RequestParam(defaultValue = "5") int topK) {
        return vectorDocumentService.search(query, topK);
    }
}
