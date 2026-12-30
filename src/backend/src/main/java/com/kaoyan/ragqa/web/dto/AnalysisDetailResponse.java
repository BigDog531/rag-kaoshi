package com.kaoyan.ragqa.web.dto;

import java.time.Instant;
import java.util.List;

/**
 * 单条分析历史详情：原始输入 + 分析结果 + 已确认薄弱点快照。
 * confirmedItems 是确认那一刻的快照，不是当前 weak_point 实时值。
 */
public record AnalysisDetailResponse(
        Long analysisId,
        Long knowledgeBaseId,
        String knowledgeBaseName,
        String question,
        String externalAnswer,
        String userAnswer,
        String note,
        String verdict,
        String summary,
        String userAnswerComment,
        String status,
        List<AnalysisItemResponse> items,
        List<CitationResponse> citations,
        List<ConfirmedWeakPointResponse> confirmedItems,
        Instant createdAt,
        Instant confirmedAt) {
}
