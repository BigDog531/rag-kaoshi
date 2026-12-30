package com.kaoyan.ragqa.web.dto;

import java.util.List;

/**
 * 作答历史分页与统计：统计口径与 items 使用同一筛选条件。
 * accuracy 为 0..1 的小数，avgDurationMs 只统计填写了用时的记录。
 */
public record QuizHistoryResponse(
        int total,
        int page,
        int size,
        int correctCount,
        double accuracy,
        long avgDurationMs,
        List<QuizHistoryItemResponse> items) {
}
