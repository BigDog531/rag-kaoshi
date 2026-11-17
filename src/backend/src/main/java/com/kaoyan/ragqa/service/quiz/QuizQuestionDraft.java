package com.kaoyan.ragqa.service.quiz;

import java.util.List;

/** 模型返回且已通过服务端校验的一道题；此对象尚未落库，不含 id 与来源 chunk。 */
public record QuizQuestionDraft(
        String stem,
        List<QuizOption> options,
        String answer,
        String explanation,
        String sourceQuote,
        String tag,
        String chapterPath) {

    public QuizQuestionDraft {
        options = options == null ? List.of() : List.copyOf(options);
    }
}
