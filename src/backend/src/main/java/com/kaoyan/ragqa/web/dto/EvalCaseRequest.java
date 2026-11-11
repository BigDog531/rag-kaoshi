package com.kaoyan.ragqa.web.dto;

/** 一道评测题：问题 + 参考答案（agent 起草、人工抽查）+ 可选章节标签。 */
public record EvalCaseRequest(String question, String referenceAnswer, String chapter) {
}
