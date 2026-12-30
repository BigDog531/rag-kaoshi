package com.kaoyan.ragqa.web.dto;

import java.util.List;

/** 统一学习记录分页；counts 按当前知识库范围统计三类总数（不受 type 过滤影响）。 */
public record LearningRecordPageResponse(
        int total,
        int limit,
        int offset,
        LearningRecordCountsResponse counts,
        List<LearningRecordResponse> items) {
}
