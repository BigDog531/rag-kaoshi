package com.kaoyan.ragqa.service.analysis;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * 一条判定结果（既用于 API 响应，也序列化进 analysis_record.items）。
 *
 * index 是 items 数组下标（0 开始），确认接口用它勾选要写入薄弱点的错误条目。
 * chunkId/documentId/fileName 是引用快照：文档删除后仍能展示来源。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AnalysisItem(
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
