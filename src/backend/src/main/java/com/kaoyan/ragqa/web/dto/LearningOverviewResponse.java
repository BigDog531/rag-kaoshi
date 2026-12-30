package com.kaoyan.ragqa.web.dto;

import java.util.List;

/** 学习闭环总览：统一学习记录计数 → 薄弱点识别 → 复习任务 → 反馈与下一步。 */
public record LearningOverviewResponse(
        LearningRecordCountsResponse records,
        LearningWeeklyResponse weekly,
        int weakChapterCount,
        int weakTagCount,
        int dueCount,
        List<WeakChapterResponse> weakChapters,
        /** 全部薄弱章节（与 /weak-chapters 同源同序）；页面一次请求即可拿全，不必再单独拉一遍。 */
        List<WeakChapterResponse> allWeakChapters,
        int openTaskCount,
        int doneTaskCount,
        int doneThisWeek,
        ReviewTaskResponse latestCompletedTask,
        LearningNextActionResponse nextAction) {
}
