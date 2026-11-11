package com.kaoyan.ragqa.service.eval;

import com.kaoyan.ragqa.web.dto.EvalCaseRequest;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 评测题库 CSV 解析：列顺序为「问题,参考答案,章节」，有表头时自动跳过。
 *
 * 手写 RFC 4180 而不是 split(",")：
 * 参考答案里经常带逗号、引号甚至换行，按逗号切会把一道题拆成好几行。
 * 编码上先按 UTF-8 解；出现替换字符时退回 GB18030——中文 Excel 默认导出的就是 GBK 系。
 */
public final class EvalCsvImporter {

    private static final Charset GB18030 = Charset.forName("GB18030");
    private static final List<String> HEADER_NAMES = List.of("问题", "question", "questions");

    private EvalCsvImporter() {
    }

    public static List<EvalCaseRequest> parse(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            throw new IllegalArgumentException("CSV 文件为空");
        }
        String text = decode(bytes);
        if (!text.isEmpty() && text.charAt(0) == '\uFEFF') {
            text = text.substring(1);
        }
        List<List<String>> rows = parseRows(text);
        List<EvalCaseRequest> cases = new ArrayList<>();
        boolean firstRecord = true;
        for (int i = 0; i < rows.size(); i++) {
            List<String> row = rows.get(i);
            if (isBlankRow(row)) {
                continue;
            }
            if (firstRecord) {
                firstRecord = false;
                if (isHeader(row)) {
                    continue;
                }
            }
            String question = cell(row, 0);
            if (question.isEmpty()) {
                throw new IllegalArgumentException("第 " + (i + 1) + " 行问题为空");
            }
            cases.add(new EvalCaseRequest(question, emptyToNull(cell(row, 1)),
                    emptyToNull(cell(row, 2))));
        }
        if (cases.isEmpty()) {
            throw new IllegalArgumentException("CSV 里没有可导入的题目");
        }
        return cases;
    }

    /**
     * 状态机逐字符读：引号内原样保留逗号与换行，两个连续引号还原成一个。
     * 只把「字段开头的引号」当引用起点，避免把回答里的 他说"你好" 误判成引用。
     */
    static List<List<String>> parseRows(String text) {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        field.append('"');
                        i++;
                    }
                    else {
                        inQuotes = false;
                    }
                }
                else {
                    field.append(c);
                }
                continue;
            }
            switch (c) {
                case '"' -> {
                    if (field.isEmpty()) {
                        inQuotes = true;
                    }
                    else {
                        field.append(c);
                    }
                }
                case ',' -> {
                    row.add(field.toString());
                    field.setLength(0);
                }
                case '\r' -> {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                        i++;
                    }
                    row.add(field.toString());
                    field.setLength(0);
                    rows.add(row);
                    row = new ArrayList<>();
                }
                case '\n' -> {
                    row.add(field.toString());
                    field.setLength(0);
                    rows.add(row);
                    row = new ArrayList<>();
                }
                default -> field.append(c);
            }
        }
        if (!field.isEmpty() || !row.isEmpty()) {
            row.add(field.toString());
            rows.add(row);
        }
        return rows;
    }

    private static boolean isHeader(List<String> row) {
        String first = cell(row, 0).toLowerCase();
        return HEADER_NAMES.contains(first);
    }

    private static boolean isBlankRow(List<String> row) {
        return row.stream().allMatch(value -> value == null || value.isBlank());
    }

    private static String cell(List<String> row, int index) {
        if (index >= row.size()) {
            return "";
        }
        String value = row.get(index);
        return value == null ? "" : value.trim();
    }

    private static String emptyToNull(String value) {
        return value.isEmpty() ? null : value;
    }

    private static String decode(byte[] bytes) {
        String utf8 = new String(bytes, StandardCharsets.UTF_8);
        if (utf8.indexOf('\uFFFD') < 0) {
            return utf8;
        }
        return new String(bytes, GB18030);
    }
}
