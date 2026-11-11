package com.kaoyan.ragqa.web.dto;

/** 人工评分：1–5 分，可附一句理由。 */
public record EvalScoreRequest(Integer score, String note) {
}
