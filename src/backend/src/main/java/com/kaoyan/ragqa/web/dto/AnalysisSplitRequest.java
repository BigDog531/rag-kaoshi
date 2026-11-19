package com.kaoyan.ragqa.web.dto;

/** 粘贴文本拆分请求：只做规则拆分，不调模型。 */
public record AnalysisSplitRequest(String text) {
}
