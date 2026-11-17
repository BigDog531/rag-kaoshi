package com.kaoyan.ragqa.web.dto;

/** 学习概览：待复习标签数、未掌握/已掌握标签数、未作答题数与题库总量。 */
public record QuizOverviewResponse(
        int dueCount,
        int unmasteredCount,
        int masteredCount,
        int unansweredCount,
        int totalQuestions) {
}
