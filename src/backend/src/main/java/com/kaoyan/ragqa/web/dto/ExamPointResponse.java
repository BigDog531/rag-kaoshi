package com.kaoyan.ragqa.web.dto;

import java.util.List;

/** 考点列表项：importance 为枚举名，importanceLabel 为中文，前端不必再维护映射。 */
public record ExamPointResponse(Long id, String chapterPath, String pointName,
                                String importance, String importanceLabel,
                                List<String> questionTypes) {
}
