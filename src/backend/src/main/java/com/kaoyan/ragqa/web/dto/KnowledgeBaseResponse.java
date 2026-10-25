package com.kaoyan.ragqa.web.dto;

/**
 * 知识库列表项（只暴露前端需要的字段，不直接返回 Entity）。
 */
public record KnowledgeBaseResponse(
        Long id,
        String name,
        String description) {
}
