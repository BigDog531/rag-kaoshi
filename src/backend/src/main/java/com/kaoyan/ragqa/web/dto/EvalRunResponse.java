package com.kaoyan.ragqa.web.dto;

import java.time.Instant;

public record EvalRunResponse(
        Long id,
        Long datasetId,
        String datasetName,
        String status,
        int profileCount,
        int caseCount,
        Instant startedAt,
        Instant finishedAt,
        String errorMessage,
        /** 自动评分状态：null 未跑过，RUNNING / SUCCEEDED / PARTIAL / FAILED。 */
        String autoScoreStatus,
        Instant autoScoredAt) {
}
