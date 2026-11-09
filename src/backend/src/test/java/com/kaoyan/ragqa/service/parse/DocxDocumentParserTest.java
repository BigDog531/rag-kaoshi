package com.kaoyan.ragqa.service.parse;

import org.apache.poi.util.Units;
import org.apache.poi.xwpf.usermodel.Document;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFStyle;
import org.apache.poi.xwpf.usermodel.XWPFStyles;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTStyle;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** DOCX 解析：标题层级、正文、表格、图片标注、空文档与损坏文件。 */
class DocxDocumentParserTest {

    @TempDir
    Path tempDir;

    private final DocxDocumentParser parser = new DocxDocumentParser();

    @Test
    void mapsHeadingsParagraphsAndTablesToMarkdown() throws IOException {
        Path file = tempDir.resolve("notes.docx");
        try (XWPFDocument document = new XWPFDocument()) {
            paragraph(document, "Heading1", "第一章 计算机网络");
            document.createParagraph().createRun().setText("计算机网络是在协议控制下的多台主机互联。");
            paragraph(document, "Heading2", "1.1 分层结构");

            XWPFTable table = document.createTable(2, 2);
            table.getRow(0).getCell(0).setText("协议");
            table.getRow(0).getCell(1).setText("层次");
            table.getRow(1).getCell(0).setText("CSMA/CD");
            table.getRow(1).getCell(1).setText("数据链路层");

            write(document, file);
        }

        ParsedDocument parsed = parser.parse(file);

        assertThat(parsed.type()).isEqualTo(DocumentType.MARKDOWN);
        assertThat(parsed.text())
                .contains("# 第一章 计算机网络")
                .contains("## 1.1 分层结构")
                .contains("计算机网络是在协议控制下的多台主机互联。")
                .contains("| 协议 | 层次 |")
                .contains("| CSMA/CD | 数据链路层 |");
        assertThat(parsed.text().indexOf("## 1.1 分层结构"))
                .isLessThan(parsed.text().indexOf("| 协议 |"));
    }

    @Test
    void recognizesChineseHeadingStyleNameAndOutlineLevel() throws IOException {
        Path file = tempDir.resolve("chinese-heading.docx");
        try (XWPFDocument document = new XWPFDocument()) {
            XWPFStyles styles = document.createStyles();
            CTStyle headingStyle = CTStyle.Factory.newInstance();
            headingStyle.setStyleId("1");
            headingStyle.addNewName().setVal("标题 1");
            headingStyle.addNewPPr().addNewOutlineLvl().setVal(java.math.BigInteger.ZERO);
            styles.addStyle(new XWPFStyle(headingStyle));

            paragraph(document, "1", "第一章 绪论");
            write(document, file);
        }

        ParsedDocument parsed = parser.parse(file);

        assertThat(parsed.text()).contains("# 第一章 绪论");
    }

    @Test
    void marksImagesAtSectionEnd() throws Exception {
        Path file = tempDir.resolve("with-image.docx");
        try (XWPFDocument document = new XWPFDocument()) {
            paragraph(document, "Heading1", "第一章 绪论");

            XWPFParagraph pictureParagraph = document.createParagraph();
            XWPFRun run = pictureParagraph.createRun();
            run.addPicture(new ByteArrayInputStream(tinyPng()), Document.PICTURE_TYPE_PNG,
                    "pixel.png", Units.toEMU(10), Units.toEMU(10));

            write(document, file);
        }

        ParsedDocument parsed = parser.parse(file);

        assertThat(parsed.text()).contains("（本节含 1 张图片，图片内容未解析）");
        assertThat(parsed.text().indexOf("（本节含 1 张图片"))
                .isGreaterThan(parsed.text().indexOf("# 第一章 绪论"));
    }

    @Test
    void rejectsDocumentWithoutText() throws IOException {
        Path file = tempDir.resolve("empty.docx");
        try (XWPFDocument document = new XWPFDocument()) {
            document.createParagraph();
            write(document, file);
        }

        assertThatThrownBy(() -> parser.parse(file))
                .isInstanceOf(DocumentParseException.class)
                .hasMessageContaining("DOCX");
    }

    @Test
    void rejectsCorruptFile() throws IOException {
        Path file = tempDir.resolve("broken.docx");
        Files.writeString(file, "this is not a docx");

        assertThatThrownBy(() -> parser.parse(file))
                .isInstanceOf(DocumentParseException.class)
                .hasMessageContaining("DOCX");
    }

    private static XWPFParagraph paragraph(XWPFDocument document, String styleId, String text) {
        XWPFParagraph paragraph = document.createParagraph();
        paragraph.setStyle(styleId);
        paragraph.createRun().setText(text);
        return paragraph;
    }

    private static void write(XWPFDocument document, Path file) throws IOException {
        try (OutputStream out = Files.newOutputStream(file)) {
            document.write(out);
        }
    }

    private static byte[] tinyPng() throws IOException {
        BufferedImage image = new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }
}
