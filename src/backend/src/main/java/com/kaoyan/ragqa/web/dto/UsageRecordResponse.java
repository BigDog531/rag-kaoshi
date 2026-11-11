package com.kaoyan.ragqa.web.dto;

import java.math.BigDecimal;
import java.time.Instant;

/** 用量页最近调用流水。 */
public record UsageRecordResponse(
        long id,
        Instant createdAt,
        String provider,
        String model,
        String callType,
        int inputTokens,
        int outputTokens,
        boolean estimated,
        boolean cached,
        boolean success,
        int latencyMs,
        BigDecimal cost,
        String errorMessage) {
}
