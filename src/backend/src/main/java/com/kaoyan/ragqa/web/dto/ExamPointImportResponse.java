package com.kaoyan.ragqa.web.dto;

import java.util.List;

/**
 * 考点 CSV 导入结果。
 * unmatchedChapters 只是提示：章节路径没对上已入库资料的标题路径，考点仍然保存，
 * 出题时会先向量检索、再关键词兜底，两者都空才跳过该考点。
 */
public record ExamPointImportResponse(int imported, int updated, int total,
                                      List<String> unmatchedChapters) {
}
