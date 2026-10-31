package com.kaoyan.ragqa.web.dto;

/**
 * 新建知识库请求：名称必填且全库唯一，描述可选。
 */
public record CreateKnowledgeBaseRequest(String name, String description) {
}
