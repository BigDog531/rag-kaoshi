package com.kaoyan.ragqa.web.dto;

import java.time.Instant;
import java.util.List;

/** 判分结果：答案、解析与原文引用都在作答后才返回；mastery 是新的连续答对次数。 */
public record QuizAnswerResponse(
        boolean correct,
        String correctOption,
        String explanation,
        String sourceQuote,
        String sourceExcerpt,
        String sourceFileName,
        boolean sourceDeleted,
        List<CitationResponse> citations,
        String tag,
        String chapterPath,
        int mastery,
        Instant nextReviewAt,
        boolean mastered,
        QuizTaskProgressResponse taskProgress) {
}
