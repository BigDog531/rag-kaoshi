package com.kaoyan.ragqa.web.dto;

/** 作答响应里的复习任务反馈：本次作答推进了哪个任务、完成没有；没有关联任务时为 null。 */
public record QuizTaskProgressResponse(
        Long taskId,
        String title,
        int completedCount,
        int targetCount,
        boolean completed,
        String feedback) {
}
