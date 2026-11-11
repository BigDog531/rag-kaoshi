package com.kaoyan.ragqa.service.eval;

import com.kaoyan.ragqa.web.dto.EvalCaseRequest;
import org.junit.jupiter.api.Test;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** CSV 导入：表头、BOM、引号、逗号、换行与 GBK 兜底都要扛住。 */
class EvalCsvImporterTest {

    @Test
    void parsesHeaderBomQuotesAndNewlines() {
        String csv = "\uFEFF问题,参考答案,章节\r\n"
                + "\"什么是 CSMA/CD？\",\"他说,\"\"先听后发\"\"\",第二章\r\n"
                + "\"TCP 三次握手\n为什么不是两次\",参考答案,第三章\r\n";

        List<EvalCaseRequest> cases = EvalCsvImporter.parse(csv.getBytes(StandardCharsets.UTF_8));

        assertThat(cases).hasSize(2);
        assertThat(cases.get(0).question()).isEqualTo("什么是 CSMA/CD？");
        assertThat(cases.get(0).referenceAnswer()).isEqualTo("他说,\"先听后发\"");
        assertThat(cases.get(0).chapter()).isEqualTo("第二章");
        assertThat(cases.get(1).question()).isEqualTo("TCP 三次握手\n为什么不是两次");
        assertThat(cases.get(1).chapter()).isEqualTo("第三章");
    }

    @Test
    void supportsNoHeaderAndBlankLines() {
        String csv = "\nQ1,A1,第一章\n\nQ2,,第二章\n";

        List<EvalCaseRequest> cases = EvalCsvImporter.parse(csv.getBytes(StandardCharsets.UTF_8));

        assertThat(cases).extracting(EvalCaseRequest::question).containsExactly("Q1", "Q2");
        assertThat(cases.get(0).referenceAnswer()).isEqualTo("A1");
        assertThat(cases.get(1).referenceAnswer()).isNull();
    }

    @Test
    void rejectsBlankQuestionWithRecordNumber() {
        String csv = "问题,参考答案\nQ1,A1\n  ,A2\n";

        assertThatThrownBy(() -> EvalCsvImporter.parse(csv.getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("第 3 行问题为空");
    }

    @Test
    void rejectsHeaderOnlyFile() {
        assertThatThrownBy(() -> EvalCsvImporter.parse(
                "问题,参考答案,章节\n".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("没有可导入的题目");
    }

    @Test
    void fallsBackToGb18030ForExcelCsv() {
        String csv = "问题,参考答案\n什么是中断？,CPU 暂停当前程序\n";
        byte[] bytes = csv.getBytes(Charset.forName("GB18030"));

        List<EvalCaseRequest> cases = EvalCsvImporter.parse(bytes);

        assertThat(cases).hasSize(1);
        assertThat(cases.get(0).question()).isEqualTo("什么是中断？");
    }
}
