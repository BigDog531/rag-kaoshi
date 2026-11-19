package com.kaoyan.ragqa.web.dto;

/** 分析请求：题目与待判定内容必填，我的作答/备注可选。 */
public record AnalysisRequest(
        Long knowledgeBaseId,
        String question,
        String externalAnswer,
        String userAnswer,
        String note) {
}
