package com.kaoyan.ragqa.web.dto;

import com.kaoyan.ragqa.service.quiz.QuizOption;

import java.time.Instant;
import java.util.List;

/**
 * 错题本条目：只包含「最近一次作答为错」的题，因此可以带正确答案与解析供复盘。
 * 重新练习请走 /api/quiz/practice?mode=wrong（不含答案），作答后再看这里。
 */
public record QuizWrongQuestionResponse(
        Long questionId,
        String stem,
        List<QuizOption> options,
        Long knowledgeBaseId,
        String knowledgeBaseName,
        String subject,
        String chapter,
        String chapterPath,
        String tag,
        String sourceFileName,
        boolean sourceDeleted,
        String selectedOption,
        String correctOption,
        String explanation,
        String sourceQuote,
        Instant lastWrongAt,
        int wrongCount) {
}
