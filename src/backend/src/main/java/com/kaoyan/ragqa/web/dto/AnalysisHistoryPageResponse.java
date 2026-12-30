package com.kaoyan.ragqa.web.dto;

import java.util.List;

/** 最近分析分页结果。 */
public record AnalysisHistoryPageResponse(
        long total,
        int page,
        int size,
        List<AnalysisHistoryItemResponse> items) {
}
