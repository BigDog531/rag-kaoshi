package com.kaoyan.ragqa.service.parse;

import org.apache.poi.sl.usermodel.PictureData;
import org.apache.poi.sl.usermodel.Placeholder;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFNotes;
import org.apache.poi.xslf.usermodel.XSLFPictureData;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTable;
import org.apache.poi.xslf.usermodel.XSLFTextBox;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** PPTX 解析：一页一节、正文/表格/备注、图片标注、纯图片失败、损坏文件。 */
class PptxDocumentParserTest {

    @TempDir
    Path tempDir;

    private final PptxDocumentParser parser = new PptxDocumentParser();

    @Test
    void createsOneSectionPerSlide() throws IOException {
        Path file = tempDir.resolve("slides.pptx");
        try (XMLSlideShow slideShow = new XMLSlideShow()) {
            XSLFSlide first = slideShow.createSlide();
            addTitle(first, "第一章 计算机网络");
            addBody(first, "数据链路层负责相邻节点之间的数据传输");

            XSLFSlide second = slideShow.createSlide();
            addTitle(second, "第二章 物理层");
            addBody(second, "物理层传输原始比特流");

            write(slideShow, file);
        }

        ParsedDocument parsed = parser.parse(file);

        assertThat(parsed.type()).isEqualTo(DocumentType.MARKDOWN);
        assertThat(parsed.text())
                .contains("## 第 1 页：第一章 计算机网络")
                .contains("## 第 2 页：第二章 物理层")
                .contains("数据链路层负责相邻节点之间的数据传输")
                .contains("物理层传输原始比特流");
        assertThat(parsed.text().indexOf("## 第 1 页"))
                .isLessThan(parsed.text().indexOf("## 第 2 页"));
    }

    @Test
    void includesTablesAndSpeakerNotes() throws IOException {
        Path file = tempDir.resolve("table-notes.pptx");
        try (XMLSlideShow slideShow = new XMLSlideShow()) {
            XSLFSlide slide = slideShow.createSlide();
            addTitle(slide, "协议对比");

            XSLFTable table = slide.createTable(2, 2);
            table.getCell(0, 0).setText("协议");
            table.getCell(0, 1).setText("层次");
            table.getCell(1, 0).setText("IP");
            table.getCell(1, 1).setText("网络层");

            XSLFNotes notes = slideShow.getNotesSlide(slide);
            XSLFTextBox notesBox = notes.createTextBox();
            notesBox.setText("老师补充：CSMA/CD 的争用期是重点");

            write(slideShow, file);
        }

        ParsedDocument parsed = parser.parse(file);

        assertThat(parsed.text())
                .contains("| 协议 | 层次 |")
                .contains("| IP | 网络层 |")
                .contains("【备注】")
                .contains("老师补充：CSMA/CD 的争用期是重点");
    }

    @Test
    void marksPicturesAsUnparsed() throws IOException {
        Path file = tempDir.resolve("with-image.pptx");
        try (XMLSlideShow slideShow = new XMLSlideShow()) {
            XSLFSlide slide = slideShow.createSlide();
            addTitle(slide, "网络拓扑");
            addBody(slide, "下图是实验室网络拓扑");

            XSLFPictureData picture = slideShow.addPicture(tinyPng(), PictureData.PictureType.PNG);
            slide.createPicture(picture);

            write(slideShow, file);
        }

        ParsedDocument parsed = parser.parse(file);

        assertThat(parsed.text()).contains("（本页含 1 张图片，图片内容未解析）");
        assertThat(parsed.text().indexOf("（本页含 1 张图片"))
                .isGreaterThan(parsed.text().indexOf("下图是实验室网络拓扑"));
    }

    @Test
    void rejectsPictureOnlyDeck() throws IOException {
        Path file = tempDir.resolve("picture-only.pptx");
        try (XMLSlideShow slideShow = new XMLSlideShow()) {
            XSLFSlide slide = slideShow.createSlide();
            XSLFPictureData picture = slideShow.addPicture(tinyPng(), PictureData.PictureType.PNG);
            slide.createPicture(picture);
            write(slideShow, file);
        }

        assertThatThrownBy(() -> parser.parse(file))
                .isInstanceOf(DocumentParseException.class)
                .hasMessageContaining("PPTX");
    }

    @Test
    void rejectsCorruptFile() throws IOException {
        Path file = tempDir.resolve("broken.pptx");
        Files.writeString(file, "this is not a pptx");

        assertThatThrownBy(() -> parser.parse(file))
                .isInstanceOf(DocumentParseException.class)
                .hasMessageContaining("PPTX");
    }

    private static void addTitle(XSLFSlide slide, String text) {
        XSLFTextBox box = slide.createTextBox();
        box.setPlaceholder(Placeholder.TITLE);
        box.setText(text);
    }

    private static void addBody(XSLFSlide slide, String text) {
        XSLFTextBox box = slide.createTextBox();
        box.setText(text);
    }

    private static void write(XMLSlideShow slideShow, Path file) throws IOException {
        try (OutputStream out = Files.newOutputStream(file)) {
            slideShow.write(out);
        }
    }

    private static byte[] tinyPng() throws IOException {
        BufferedImage image = new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }
}
