package com.kaoyan.ragqa.web.dto;

import java.time.Instant;

/** 薄弱点：按标签聚合的掌握度；知识库删除后 knowledgeBaseId/Name 为空，但记录保留。 */
public record QuizWeakPointResponse(
        Long id,
        Long knowledgeBaseId,
        String knowledgeBaseName,
        String tag,
        String chapterPath,
        int mastery,
        int correctCount,
        int wrongCount,
        Instant lastAnsweredAt,
        Instant nextReviewAt) {
}
