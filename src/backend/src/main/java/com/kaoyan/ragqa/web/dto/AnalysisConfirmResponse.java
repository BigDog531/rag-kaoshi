package com.kaoyan.ragqa.web.dto;

import java.util.List;

/** 确认结果：同一个标签的多条错误只计一次；重复确认返回 alreadyConfirmed=true。 */
public record AnalysisConfirmResponse(
        Long analysisId,
        boolean alreadyConfirmed,
        int confirmedCount,
        List<QuizWeakPointResponse> weakPoints) {
}
