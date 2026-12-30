package com.kaoyan.ragqa.web.dto;

import java.util.List;

/**
 * 薄弱点识别的章节粒度结果。
 *
 * weakScore = 60% × 章节答错率 + 40% × 章节未掌握考点占比（0..100）；
 * level：WEAK（≥50）/ MEDIUM（≥20）/ GOOD（<20）。
 */
public record WeakChapterResponse(
        Long knowledgeBaseId,
        String knowledgeBaseName,
        String subject,
        String chapter,
        int answered,
        int correct,
        int wrong,
        double accuracy,
        int tagCount,
        int unmasteredCount,
        int dueCount,
        int masteredCount,
        int weakScore,
        String level,
        int keyPointCount,
        List<WeakTagResponse> weakTags) {
}
