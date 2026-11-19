package com.kaoyan.ragqa.web.dto;

/** 拆分结果：三栏永远可编辑；strategy 告诉前端是按标记、分隔线还是段落拆的。 */
public record AnalysisSplitResponse(
        String question,
        String externalAnswer,
        String userAnswer,
        String strategy) {
}
