package com.kaoyan.ragqa.web.dto;

import java.util.List;

/** 单条考点新增/编辑请求；knowledgeBaseId 新增时必填，编辑时忽略（归属不可改）。 */
public record ExamPointRequest(
        Long knowledgeBaseId,
        String chapterPath,
        String pointName,
        String importance,
        List<String> questionTypes) {
}
