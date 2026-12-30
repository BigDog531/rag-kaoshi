package com.kaoyan.ragqa.web.dto;

import com.kaoyan.ragqa.service.quiz.QuizOption;

import java.util.List;

/**
 * 练习中的一道题：刻意不含 correctOption / explanation / sourceQuote，
 * 避免前端在作答前就能从接口拿到答案。
 * subject / chapter 是筛选维度，老数据可能为空字符串以外的占位值（其他 / 未分类）。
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
        int mastery,
        String subject,
        String chapter) {

    public QuizPracticeItemResponse(Long questionId, String stem, List<QuizOption> options,
                                    String tag, String chapterPath, String sourceFileName,
                                    boolean sourceDeleted, boolean review, int mastery) {
        this(questionId, stem, options, tag, chapterPath, sourceFileName,
                sourceDeleted, review, mastery, null, null);
    }
}
