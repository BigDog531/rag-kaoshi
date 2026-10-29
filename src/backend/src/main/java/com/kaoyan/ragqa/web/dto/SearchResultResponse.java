package com.kaoyan.ragqa.web.dto;

/** 检索命中片段：文本 + 相似度 + 来源，供人工验收与 F7 组装 Prompt/出处。 */
public record SearchResultResponse(
        Long chunkId,
        Long documentId,
        String fileName,
        String text,
        double score) {
}
