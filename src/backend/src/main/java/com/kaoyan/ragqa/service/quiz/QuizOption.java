package com.kaoyan.ragqa.service.quiz;

/** 单选题选项：key 固定为 A–D，text 为选项正文（已去首尾空白）。 */
public record QuizOption(String key, String text) {
}
