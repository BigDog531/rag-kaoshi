package com.kaoyan.ragqa.service.parse;

import java.util.List;

/**
 * OOXML 表格 → Markdown 管道表（DOCX / PPTX 共用）。
 * 首行作表头；单元格里的 "|" 转义、换行压成空格；短行补空单元格，保证列数一致。
 */
final class MarkdownTable {

    private MarkdownTable() {
    }

    static String toMarkdown(List<List<String>> rows) {
        if (rows == null || rows.isEmpty()) {
            return "";
        }
        int columns = rows.stream()
                .mapToInt(row -> row == null ? 0 : row.size())
                .max()
                .orElse(0);
        if (columns == 0) {
            return "";
        }

        StringBuilder result = new StringBuilder();
        appendRow(result, rows.get(0), columns);
        result.append('\n');
        appendSeparator(result, columns);
        for (int i = 1; i < rows.size(); i++) {
            result.append('\n');
            appendRow(result, rows.get(i), columns);
        }
        return result.toString();
    }

    private static void appendRow(StringBuilder out, List<String> row, int columns) {
        out.append('|');
        for (int i = 0; i < columns; i++) {
            String value = row != null && i < row.size() ? cell(row.get(i)) : "";
            out.append(' ').append(value).append(" |");
        }
    }

    private static void appendSeparator(StringBuilder out, int columns) {
        out.append('|');
        for (int i = 0; i < columns; i++) {
            out.append(" --- |");
        }
    }

    private static String cell(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("\r\n", " ")
                .replace('\r', ' ')
                .replace('\n', ' ')
                .replace("|", "\\|")
                .strip();
    }
}
