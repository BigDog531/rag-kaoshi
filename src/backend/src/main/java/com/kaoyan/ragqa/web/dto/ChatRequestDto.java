package com.kaoyan.ragqa.web.dto;

/**
 * 调试接口的请求体：prompt 必填；systemPrompt 与 temperature 可省略。
 * F7 会把检索到的资料拼成 systemPrompt 再调用同一套服务。
 */
public record ChatRequestDto(String systemPrompt, String prompt, Double temperature) {
}
