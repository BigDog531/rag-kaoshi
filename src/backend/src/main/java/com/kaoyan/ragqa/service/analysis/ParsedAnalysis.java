package com.kaoyan.ragqa.service.analysis;

import com.kaoyan.ragqa.web.dto.CitationResponse;

import java.util.List;

/** 校验通过的分析结果：总体结论由条目推导，引用只保留真正用到的片段。 */
public record ParsedAnalysis(
        String verdict,
        String summary,
        List<AnalysisItem> items,
        List<CitationResponse> citations,
        String userAnswerComment) {
}
