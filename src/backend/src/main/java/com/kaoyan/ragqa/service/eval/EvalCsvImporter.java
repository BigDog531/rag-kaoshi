package com.kaoyan.ragqa.service.eval;

import com.kaoyan.ragqa.service.common.CsvRows;
import com.kaoyan.ragqa.web.dto.EvalCaseRequest;

import java.util.ArrayList;
import java.util.List;

/**
 * 评测题库 CSV 解析：列顺序为「问题,参考答案,章节」，有表头时自动跳过。
 *
 * CSV 行解析与编码兜底统一走 {@link CsvRows}，与考点 CSV 导入共用同一套 RFC 4180 规则。
 */
public final class EvalCsvImporter {

    private static final List<String> HEADER_NAMES = List.of("问题", "question", "questions");

    private EvalCsvImporter() {
    }

    public static List<EvalCaseRequest> parse(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            throw new IllegalArgumentException("CSV 文件为空");
        }
        String text = CsvRows.decode(bytes);
        if (!text.isEmpty() && text.charAt(0) == '\uFEFF') {
            text = text.substring(1);
        }
        List<List<String>> rows = CsvRows.parse(text);
        List<EvalCaseRequest> cases = new ArrayList<>();
        boolean firstRecord = true;
        for (int i = 0; i < rows.size(); i++) {
            List<String> row = rows.get(i);
            if (CsvRows.isBlankRow(row)) {
                continue;
            }
            if (firstRecord) {
                firstRecord = false;
                if (isHeader(row)) {
                    continue;
                }
            }
            String question = CsvRows.cell(row, 0);
            if (question.isEmpty()) {
                throw new IllegalArgumentException("第 " + (i + 1) + " 行问题为空");
            }
            cases.add(new EvalCaseRequest(question, emptyToNull(CsvRows.cell(row, 1)),
                    emptyToNull(CsvRows.cell(row, 2))));
        }
        if (cases.isEmpty()) {
            throw new IllegalArgumentException("CSV 里没有可导入的题目");
        }
        return cases;
    }

    private static boolean isHeader(List<String> row) {
        String first = CsvRows.cell(row, 0).toLowerCase();
        return HEADER_NAMES.contains(first);
    }

    private static String emptyToNull(String value) {
        return value.isEmpty() ? null : value;
    }
}
