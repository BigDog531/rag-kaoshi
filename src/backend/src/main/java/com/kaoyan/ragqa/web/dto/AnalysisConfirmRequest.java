package com.kaoyan.ragqa.web.dto;

import java.util.List;

/** 确认写薄弱点：itemIndexes 指向分析结果里的错误条目；为空时 400。 */
public record AnalysisConfirmRequest(List<Integer> itemIndexes) {
}
