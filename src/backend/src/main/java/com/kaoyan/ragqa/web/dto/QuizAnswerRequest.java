package com.kaoyan.ragqa.web.dto;

/** 作答请求：choice 必须是该题选项之一；elapsedMs 为选填的本题用时（毫秒）。 */
public record QuizAnswerRequest(String choice, Long elapsedMs) {

    public QuizAnswerRequest(String choice) {
        this(choice, null);
    }
}
