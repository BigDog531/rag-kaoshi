package com.kaoyan.ragqa.web.dto;

import java.time.Instant;

/** 薄弱章节里的一个未掌握考点标签。 */
public record WeakTagResponse(
        String tag,
        int mastery,
        int correctCount,
        int wrongCount,
        Instant nextReviewAt) {
}
