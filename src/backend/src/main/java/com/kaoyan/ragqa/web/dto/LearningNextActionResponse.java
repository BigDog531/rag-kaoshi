package com.kaoyan.ragqa.web.dto;

/**
 * 闭环下一步建议：DO_TASK（先完成进行中的复习任务）/ GENERATE_TASKS（有薄弱章节，去生成任务）/
 * START_LEARNING（还没有任何学习记录）/ KEEP_GOING（当前没有明显薄弱章节）。
 */
public record LearningNextActionResponse(String code, String label) {
}
