package com.kaoyan.ragqa.web.dto;

import java.time.Instant;

/** 出题任务状态：前端轮询用；generatedCount/failedCount 在任务运行中会持续增长。 */
public record QuizGenerationJobResponse(
        Long jobId,
        Long knowledgeBaseId,
        String status,
        int requestedCount,
        int generatedCount,
        int failedCount,
        String errorMessage,
        Instant startedAt,
        Instant finishedAt) {
}
