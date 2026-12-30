package com.kaoyan.ragqa.web.dto;

import java.time.Instant;

/** 统一学习记录的一条：刷题作答 / 外部资料分析 / 知识问答提问。 */
public record LearningRecordResponse(
        String type,
        Long refId,
        Long knowledgeBaseId,
        String knowledgeBaseName,
        String title,
        String subject,
        String chapter,
        String tag,
        Boolean correct,
        String verdict,
        Instant occurredAt) {
}
