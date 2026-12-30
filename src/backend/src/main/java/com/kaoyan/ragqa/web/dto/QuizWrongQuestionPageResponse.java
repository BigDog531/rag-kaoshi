package com.kaoyan.ragqa.web.dto;

import java.util.List;

/** 错题本分页：total 是当前筛选下的错题总数，items 按最近答错时间倒序。 */
public record QuizWrongQuestionPageResponse(int total, List<QuizWrongQuestionResponse> items) {
}
