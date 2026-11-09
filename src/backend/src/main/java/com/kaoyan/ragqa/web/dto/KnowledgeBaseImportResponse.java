package com.kaoyan.ragqa.web.dto;

import java.util.List;

/**
 * 导入结果：三类计数 + 最多 20 条失败明细，前端直接展示。
 */
public record KnowledgeBaseImportResponse(int imported, int skipped, int failed,
                                          List<ImportFailure> failures) {

    public record ImportFailure(String fileName, String reason) {
    }
}
