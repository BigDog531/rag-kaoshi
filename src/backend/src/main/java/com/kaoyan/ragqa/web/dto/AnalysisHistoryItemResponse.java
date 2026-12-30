package com.kaoyan.ragqa.web.dto;

import java.time.Instant;

/** 最近分析列表项：只带摘要与统计，不返回原始输入和逐条判定正文。 */
public record AnalysisHistoryItemResponse(
        Long analysisId,
        Long knowledgeBaseId,
        String knowledgeBaseName,
        String question,
        String verdict,
        String summary,
        String status,
        int itemCount,
        int confirmedCount,
        Instant createdAt,
        Instant confirmedAt) {
}
