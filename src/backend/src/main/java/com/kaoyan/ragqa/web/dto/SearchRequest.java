package com.kaoyan.ragqa.web.dto;

/** 检索请求：topK 可省略（用配置默认值），范围 1..50。 */
public record SearchRequest(String query, Integer topK) {
}
