package com.kaoyan.ragqa.web.dto;

/** 作答请求：本轮只支持单选题，choice 必须是该题 options 中的 key。 */
public record QuizAnswerRequest(String choice) {
}
