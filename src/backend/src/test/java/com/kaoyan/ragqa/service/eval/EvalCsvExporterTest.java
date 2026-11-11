package com.kaoyan.ragqa.service.eval;

import com.kaoyan.ragqa.web.dto.CitationResponse;
import com.kaoyan.ragqa.web.dto.EvalResultResponse;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** CSV 导出的硬约束：BOM、列数、转义与空值。Excel 打不开或串列都算失败。 */
class EvalCsvExporterTest {

    @Test
    void writesBomHeaderAndEscapesSpecialCharacters() {
        EvalResultResponse tricky = new EvalResultResponse(
                1L, 10L, 1, "第二章", "什么是 CSMA/CD？", "先听后发",
                "deepseek-chat", "deepseek-chat",
                "他说,\"先听后发\"\n再发送",
                true,
                List.of(new CitationResponse(1, 1001L, 247L, "408.md", "片段", 0.8)),
                120, 30, new BigDecimal("0.001200"), 800, true, null, 5, "要点齐全", 4, "自动评语");
        EvalResultResponse failed = new EvalResultResponse(
                2L, 11L, 2, null, "什么是冲突域？", null,
                "deepseek-reasoner", "deepseek-reasoner",
                null, false, List.of(), 0, 0, null, 12, false, "上游 500", null, null, null, null);

        byte[] bytes = EvalCsvExporter.toCsv(List.of(tricky, failed));

        assertThat(bytes[0] & 0xFF).isEqualTo(0xEF);
        assertThat(bytes[1] & 0xFF).isEqualTo(0xBB);
        assertThat(bytes[2] & 0xFF).isEqualTo(0xBF);

        String csv = new String(bytes, StandardCharsets.UTF_8).substring(1);
        String[] lines = csv.split("\r\n");
        assertThat(lines[0].split(",", -1)).hasSize(16);
        assertThat(lines[0]).startsWith("题号,章节,问题,模型,回答,是否命中资料,引用数");
        assertThat(lines[0]).endsWith("人工评分,备注,自动评分,自动评语");
        assertThat(lines[1]).contains("\"他说,\"\"先听后发\"\"\n再发送\"");
        assertThat(lines[1]).contains(",是,1,120,30,0.001200,800,是,5,要点齐全,4,自动评语");
        // 空章节/空回答/空费用/空评分都保留占位逗号，不能少列
        assertThat(lines[2]).startsWith("2,,什么是冲突域？,deepseek-reasoner,");
        assertThat(lines[2]).contains(",deepseek-reasoner,,否,0,0,0,,12,否,,,,");
    }

    @Test
    void truncatesVeryLongAnswer() {
        String longAnswer = "答".repeat(40_000);
        EvalResultResponse row = new EvalResultResponse(
                1L, 1L, 1, null, "问题", null, "档案", "model", longAnswer,
                false, List.of(), 1, 1, null, 1, true, null, null, null, null, null);

        String csv = new String(EvalCsvExporter.toCsv(List.of(row)), StandardCharsets.UTF_8);

        assertThat(csv).contains("…（已截断）");
        assertThat(csv.length()).isLessThan(longAnswer.length());
    }
}
