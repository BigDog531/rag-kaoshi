package com.kaoyan.ragqa.web.dto;

/** 出题请求：知识库必填，count 省略时按 10 道处理，服务端限制 1–10。 */
public record QuizGenerateRequest(Long knowledgeBaseId, Integer count) {
}
