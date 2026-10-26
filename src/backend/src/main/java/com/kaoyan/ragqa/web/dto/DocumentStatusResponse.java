package com.kaoyan.ragqa.web.dto;

import com.kaoyan.ragqa.entity.enums.DocumentStatus;

import java.time.Instant;

/** 单文档状态：前端轮询用，含块数与失败原因。 */
public record DocumentStatusResponse(
        Long documentId,
        Long knowledgeBaseId,
        String fileName,
        DocumentStatus status,
        String errorMessage,
        long chunkCount,
        Instant createdAt) {
}
