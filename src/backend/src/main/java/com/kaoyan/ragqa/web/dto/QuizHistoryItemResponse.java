package com.kaoyan.ragqa.web.dto;

import java.time.Instant;

/** 作答历史单条：保留每次作答的选项、对错、用时与当时题目快照字段。 */
public record QuizHistoryItemResponse(
        Long recordId,
        Long questionId,
        String stem,
        String subject,
        String chapter,
        String chapterPath,
        String tag,
        String selectedOption,
        String correctOption,
        boolean correct,
        String explanation,
        String sourceQuote,
        String sourceFileName,
        boolean sourceDeleted,
        Integer durationMs,
        Instant answeredAt) {
}
