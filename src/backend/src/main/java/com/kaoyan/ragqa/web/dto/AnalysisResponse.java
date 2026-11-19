package com.kaoyan.ragqa.web.dto;

import java.util.List;

/**
 * 分析结果。status=PREVIEW：此时尚未写薄弱点；
 * verdict 为总体结论（CORRECT / HAS_ERROR / NOT_COVERED），条目各自也有 verdict。
 */
public record AnalysisResponse(
        Long analysisId,
        String status,
        String verdict,
        String summary,
        String userAnswerComment,
        List<AnalysisItemResponse> items,
        List<CitationResponse> citations) {
}
