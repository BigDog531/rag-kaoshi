package com.kaoyan.ragqa.web.dto;

/**
 * 修改知识库：整体更新语义（PUT），名称必填，描述可为空。
 */
public record UpdateKnowledgeBaseRequest(String name, String description) {
}
