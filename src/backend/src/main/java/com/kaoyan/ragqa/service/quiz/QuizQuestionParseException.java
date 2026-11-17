package com.kaoyan.ragqa.service.quiz;

/**
 * 模型输出未通过校验。
 * message 是可直接回喂给模型的中文原因，用于一次修复重试；不面向最终用户展示。
 */
public class QuizQuestionParseException extends RuntimeException {

    public QuizQuestionParseException(String message) {
        super(message);
    }
}
