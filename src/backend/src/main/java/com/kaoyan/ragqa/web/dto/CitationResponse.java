package com.kaoyan.ragqa.web.dto;

/**
 * 引用片段：index 与 Prompt 中的 [n] 一一对应，前端可直接渲染“出处 1/2/3”。
 */
public record CitationResponse(
        int index,
        Long chunkId,
        Long documentId,
        String fileName,
        String text,
        double score) {
}
