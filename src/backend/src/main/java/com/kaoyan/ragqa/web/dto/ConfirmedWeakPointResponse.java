package com.kaoyan.ragqa.web.dto;

import java.time.Instant;

/**
 * 确认分析时写入薄弱点的快照条目。
 * 它记录的是「当时确认后薄弱点的样子」，不随之后刷题变化，用来区分分析历史与当前薄弱点。
 */
public record ConfirmedWeakPointResponse(
        Long id,
        String tag,
        String chapterPath,
        int mastery,
        int wrongCount,
        Instant nextReviewAt) {
}
