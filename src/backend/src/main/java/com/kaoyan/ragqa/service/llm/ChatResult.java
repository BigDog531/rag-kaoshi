package com.kaoyan.ragqa.service.llm;

/**
 * 大模型回答结果；streamed 区分是否走了流式路径，供调试接口与前端核对。
 */
public record ChatResult(String content, String model, boolean streamed) {
}
