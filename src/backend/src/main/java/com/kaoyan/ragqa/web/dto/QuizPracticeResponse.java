package com.kaoyan.ragqa.web.dto;

import java.util.List;

/** 练习列表：dueCount 是「到期薄弱点标签数」，不是到期题目数（计划 D6）。 */
public record QuizPracticeResponse(int dueCount, List<QuizPracticeItemResponse> items) {
}
