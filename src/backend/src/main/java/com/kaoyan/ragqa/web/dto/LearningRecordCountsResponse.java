package com.kaoyan.ragqa.web.dto;

/** 三类学习行为各自的记录条数；total 为三者之和。 */
public record LearningRecordCountsResponse(int quiz, int analysis, int chat, int total) {
}
