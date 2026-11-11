package com.kaoyan.ragqa.service.eval;

import com.kaoyan.ragqa.web.dto.EvalResultResponse;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 评测结果导出：UTF-8 BOM + CRLF，Excel 双击打开不乱码。
 * 回答可能很长，超过 Excel 单元格上限前先截断，避免整行显示异常。
 */
public final class EvalCsvExporter {

    private static final String HEADER = String.join(",",
            "题号", "章节", "问题", "模型", "回答", "是否命中资料", "引用数",
            "输入 token", "输出 token", "费用(元)", "耗时(ms)", "是否成功",
            "人工评分", "备注", "自动评分", "自动评语");

    private static final int MAX_CELL = 32_000;
    private static final String TRUNCATED = "…（已截断）";

    private EvalCsvExporter() {
    }

    public static byte[] toCsv(List<EvalResultResponse> results) {
        StringBuilder sb = new StringBuilder();
        sb.append('\uFEFF');
        sb.append(HEADER).append("\r\n");
        for (EvalResultResponse result : results) {
            appendRow(sb, result);
            sb.append("\r\n");
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void appendRow(StringBuilder sb, EvalResultResponse result) {
        sb.append(result.seq()).append(',');
        sb.append(cell(result.chapter())).append(',');
        sb.append(cell(result.question())).append(',');
        sb.append(cell(result.model())).append(',');
        sb.append(cell(result.answer())).append(',');
        sb.append(result.grounded() ? "是" : "否").append(',');
        sb.append(result.citations() == null ? 0 : result.citations().size()).append(',');
        sb.append(result.inputTokens()).append(',');
        sb.append(result.outputTokens()).append(',');
        sb.append(cell(plain(result.cost()))).append(',');
        sb.append(result.latencyMs()).append(',');
        sb.append(result.success() ? "是" : "否").append(',');
        sb.append(result.manualScore() == null ? "" : result.manualScore()).append(',');
        sb.append(cell(result.manualNote())).append(',');
        sb.append(result.autoScore() == null ? "" : result.autoScore()).append(',');
        sb.append(cell(result.autoNote()));
    }

    private static String plain(BigDecimal value) {
        return value == null ? "" : value.toPlainString();
    }

    /** RFC 4180：含逗号/引号/换行的字段整体加引号，内部引号翻倍。 */
    private static String cell(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        String text = value.length() > MAX_CELL
                ? value.substring(0, MAX_CELL) + TRUNCATED
                : value;
        if (text.indexOf(',') < 0 && text.indexOf('"') < 0
                && text.indexOf('\n') < 0 && text.indexOf('\r') < 0) {
            return text;
        }
        return '"' + text.replace("\"", "\"\"") + '"';
    }
}
