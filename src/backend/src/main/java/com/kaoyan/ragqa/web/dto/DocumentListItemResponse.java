package com.kaoyan.ragqa.web.dto;

import com.kaoyan.ragqa.entity.enums.DocumentStatus;

import java.time.Instant;

/** 文档列表项：不含 storagePath 等内部字段。 */
public record DocumentListItemResponse(
        Long documentId,
        String fileName,
        DocumentStatus status,
        String errorMessage,
        long chunkCount,
        Instant createdAt) {
}
