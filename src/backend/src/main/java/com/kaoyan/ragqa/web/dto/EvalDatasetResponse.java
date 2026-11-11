package com.kaoyan.ragqa.web.dto;

import java.time.Instant;

public record EvalDatasetResponse(
        Long id,
        String name,
        Long knowledgeBaseId,
        String knowledgeBaseName,
        int version,
        long caseCount,
        Instant createdAt) {
}
