package com.kaoyan.ragqa.web.dto;

/** 非流式问答的响应：model 用于核对“配置里的模型名是否真的生效”。 */
public record ChatResponseDto(String content, String model, boolean streamed) {
}
