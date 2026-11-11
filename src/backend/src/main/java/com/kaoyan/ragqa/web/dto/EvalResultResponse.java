package com.kaoyan.ragqa.web.dto;

import java.math.BigDecimal;
import java.util.List;

/** 一条评测结果：同一题在不同模型下的回答与花费，供并排对比和人工打分。 */
public record EvalResultResponse(
        Long id,
        Long caseId,
        int seq,
        String chapter,
        String question,
        String referenceAnswer,
        String profileName,
        String model,
        String answer,
        boolean grounded,
        List<CitationResponse> citations,
        int inputTokens,
        int outputTokens,
        BigDecimal cost,
        int latencyMs,
        boolean success,
        String errorMessage,
        Integer manualScore,
        String manualNote,
        /** LLM 自动评分；与人工评分分开存，互不覆盖。 */
        Integer autoScore,
        String autoNote) {
}
