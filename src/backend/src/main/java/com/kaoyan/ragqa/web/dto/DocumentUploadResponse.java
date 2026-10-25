package com.kaoyan.ragqa.web.dto;

import com.kaoyan.ragqa.entity.enums.DocumentStatus;

/**
 * 上传响应：documentId 供前端后续查询文档状态 / 检索引用使用。
 * duplicate=true 表示同一知识库内已有相同内容，返回的是已有文档。
 */
public record DocumentUploadResponse(
        Long documentId,
        String fileName,
        DocumentStatus status,
        long size,
        boolean duplicate) {
}
