package com.kaoyan.ragqa.web.dto;

import java.time.Instant;

/** 针对性复习任务：PRACTICE 通过答题自动推进，REVIEW 为无题可练时的回看任务（手动完成）。 */
public record ReviewTaskResponse(
        Long id,
        Long knowledgeBaseId,
        String knowledgeBaseName,
        String taskType,
        String subject,
        String chapter,
        String tag,
        String chapterPath,
        String title,
        String reason,
        int targetCount,
        int completedCount,
        int correctCount,
        double accuracy,
        String status,
        Integer masteryBefore,
        Integer masteryAfter,
        String feedback,
        Instant createdAt,
        Instant updatedAt,
        Instant completedAt) {
}
