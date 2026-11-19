package com.kaoyan.ragqa.web.dto;

/**
 * 一条判定结果。
 * index 是 items 数组下标（0 开始），确认接口用它勾选要写入薄弱点的错误条目；
 * chunkId/documentId/fileName 是引用快照，文档删除后仍能展示来源。
 */
public record AnalysisItemResponse(
        int index,
        String claim,
        String verdict,
        String sourceQuote,
        String correction,
        String tag,
        String chapterPath,
        Long chunkId,
        Long documentId,
        String fileName) {
}
