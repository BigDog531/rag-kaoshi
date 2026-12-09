package com.kaoyan.ragqa.service.exampoint;

import com.kaoyan.ragqa.entity.enums.ExamPointImportance;
import org.junit.jupiter.api.Test;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 考点 CSV 解析：表头/编码/分隔符/重复与非法值的边界行为。 */
class ExamPointCsvImporterTest {

    @Test
    void parsesStandardCsvWithHeader() {
        String csv = """
                章节路径,考点,重要度,题型
                408 计算机网络 · 网络层 > 13. 路由算法与路由协议,RIP 的距离向量更新,重点,单选
                408 计算机网络 · 网络层 > 9. 地址解析协议 ARP,ARP 工作过程,掌握,单选/计算
                """;

        List<ExamPointCsvImporter.Draft> drafts = ExamPointCsvImporter.parse(utf8(csv));

        assertThat(drafts).hasSize(2);
        assertThat(drafts.get(0).chapterPath())
                .isEqualTo("408 计算机网络 · 网络层 > 13. 路由算法与路由协议");
        assertThat(drafts.get(0).pointName()).isEqualTo("RIP 的距离向量更新");
        assertThat(drafts.get(0).importance()).isEqualTo(ExamPointImportance.KEY);
        assertThat(drafts.get(0).questionTypes()).isEqualTo("SINGLE_CHOICE");
        assertThat(drafts.get(1).importance()).isEqualTo(ExamPointImportance.MASTER);
        assertThat(drafts.get(1).questionTypes()).isEqualTo("SINGLE_CHOICE,CALCULATION");
    }

    @Test
    void parsesWithoutHeaderAndAcceptsEnglishImportance() {
        String csv = """
                第1章 操作系统 > 1.2 进程管理,进程与线程的区别,MASTER,
                第1章 操作系统 > 1.3 调度,调度算法,KEY,计算
                """;

        List<ExamPointCsvImporter.Draft> drafts = ExamPointCsvImporter.parse(utf8(csv));

        assertThat(drafts).hasSize(2);
        assertThat(drafts.get(0).importance()).isEqualTo(ExamPointImportance.MASTER);
        assertThat(drafts.get(0).questionTypes()).isEqualTo("SINGLE_CHOICE");
        assertThat(drafts.get(1).importance()).isEqualTo(ExamPointImportance.KEY);
        assertThat(drafts.get(1).questionTypes()).isEqualTo("CALCULATION");
    }

    @Test
    void normalizesQuestionTypesAndSkipsBlankRows() {
        String csv = "\uFEFF章节路径,考点,重要度,题型\n"
                + "第2章,海明码,重点,计算、单选、综合\n"
                + "\n"
                + "第2章,CRC,掌握,单选 综合\n";

        List<ExamPointCsvImporter.Draft> drafts = ExamPointCsvImporter.parse(utf8(csv));

        assertThat(drafts).hasSize(2);
        assertThat(drafts.get(0).questionTypes())
                .isEqualTo("SINGLE_CHOICE,COMPREHENSIVE,CALCULATION");
        assertThat(drafts.get(1).questionTypes()).isEqualTo("SINGLE_CHOICE,COMPREHENSIVE");
    }

    @Test
    void rejectsUnknownImportanceWithRecordNumber() {
        String csv = """
                章节路径,考点,重要度,题型
                第2章,海明码,必考,单选
                """;

        assertThatThrownBy(() -> ExamPointCsvImporter.parse(utf8(csv)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("第 1 条记录")
                .hasMessageContaining("必考");
    }

    @Test
    void rejectsUnknownQuestionType() {
        String csv = "第2章,海明码,重点,判断题\n";

        assertThatThrownBy(() -> ExamPointCsvImporter.parse(utf8(csv)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("判断题");
    }

    @Test
    void rejectsDuplicateChapterAndPoint() {
        String csv = """
                章节路径,考点,重要度,题型
                第2章,海明码,重点,单选
                第2章,海明码,掌握,计算
                """;

        assertThatThrownBy(() -> ExamPointCsvImporter.parse(utf8(csv)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("重复");
    }

    @Test
    void decodesGb18030ExportFromExcel() {
        String csv = "章节路径,考点,重要度,题型\n第3章,二进制除法,重点,计算\n";
        byte[] bytes = csv.getBytes(Charset.forName("GB18030"));

        List<ExamPointCsvImporter.Draft> drafts = ExamPointCsvImporter.parse(bytes);

        assertThat(drafts).hasSize(1);
        assertThat(drafts.get(0).pointName()).isEqualTo("二进制除法");
    }

    @Test
    void rejectsEmptyFileAndEmptyBody() {
        assertThatThrownBy(() -> ExamPointCsvImporter.parse(new byte[0]))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("为空");
        assertThatThrownBy(() -> ExamPointCsvImporter.parse(utf8("章节路径,考点,重要度,题型\n")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("没有可导入");
    }

    private static byte[] utf8(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }
}
