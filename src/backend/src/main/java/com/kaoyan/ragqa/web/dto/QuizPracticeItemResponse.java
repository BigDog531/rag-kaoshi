package com.kaoyan.ragqa.web.dto;

import com.kaoyan.ragqa.service.quiz.QuizOption;

import java.util.List;

/**
 * 练习中的一道题：刻意不含 correctOption / explanation / sourceQuote，
 * 避免前端在作答前就能从接口拿到答案。
 */
public record QuizPracticeItemResponse(
        Long questionId,
        String stem,
        List<QuizOption> options,
        String tag,
        String chapterPath,
        String sourceFileName,
        boolean sourceDeleted,
        boolean review,
        int mastery) {
}
