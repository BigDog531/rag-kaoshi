package com.kaoyan.ragqa.web.dto;

/** 生成复习任务：knowledgeBaseId 必填；chapter 可选（只给该章节生成）；count 默认 3、范围 1..10。 */
public record ReviewTaskGenerateRequest(Long knowledgeBaseId, String chapter, Integer count) {
}
