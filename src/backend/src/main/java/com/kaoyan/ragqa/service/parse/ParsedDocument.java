package com.kaoyan.ragqa.service.parse;

/** 解析结果：纯文本 + 类型，后续分块只依赖这两项。 */
public record ParsedDocument(String text, DocumentType type) {
}
