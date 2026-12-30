package com.kaoyan.ragqa.web.dto;

/** 近 7 天 vs 前 7 天的学习反馈：刷题正确率变化 + 问答/分析活跃数。 */
public record LearningWeeklyResponse(
        int quizAnswers,
        int quizCorrect,
        double accuracy,
        int prevQuizAnswers,
        int prevQuizCorrect,
        double prevAccuracy,
        Double accuracyDelta,
        int chatQuestions,
        int analysisRecords) {
}
