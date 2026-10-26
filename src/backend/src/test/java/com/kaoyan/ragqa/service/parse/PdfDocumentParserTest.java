package com.kaoyan.ragqa.service.parse;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * PDFBox 3.x 解析测试：正常文本、损坏文件、加密文件、无文本页面。
 * 不在测试里生成中文 PDF——依赖系统字体，跨机器不稳定；中文样本留浏览器手工验收。
 */
class PdfDocumentParserTest {

    @TempDir
    Path tempDir;

    private final PdfDocumentParser parser = new PdfDocumentParser();

    @Test
    void extractsTextFromTextBasedPdf() throws IOException {
        Path file = tempDir.resolve("simple.pdf");
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage();
            document.addPage(page);
            try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
                stream.beginText();
                stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                stream.newLineAtOffset(72, 700);
                stream.showText("Data link layer notes");
                stream.endText();
            }
            document.save(file.toFile());
        }

        ParsedDocument parsed = parser.parse(file);

        assertThat(parsed.type()).isEqualTo(DocumentType.PDF);
        assertThat(parsed.text()).contains("Data link layer notes");
    }

    @Test
    void rejectsCorruptPdf() throws IOException {
        Path file = tempDir.resolve("broken.pdf");
        Files.write(file, "this is not a pdf".getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> parser.parse(file))
                .isInstanceOf(DocumentParseException.class)
                .hasMessageContaining("PDF");
    }

    @Test
    void rejectsEncryptedPdf() throws IOException {
        Path file = tempDir.resolve("encrypted.pdf");
        try (PDDocument document = new PDDocument()) {
            document.addPage(new PDPage());
            StandardProtectionPolicy policy = new StandardProtectionPolicy(
                    "owner-password", "user-password", new AccessPermission());
            policy.setEncryptionKeyLength(128);
            document.protect(policy);
            document.save(file.toFile());
        }

        assertThatThrownBy(() -> parser.parse(file))
                .isInstanceOf(DocumentParseException.class)
                .hasMessageContaining("加密");
    }

    @Test
    void rejectsPdfWithoutExtractableText() throws IOException {
        Path file = tempDir.resolve("empty.pdf");
        try (PDDocument document = new PDDocument()) {
            document.addPage(new PDPage());
            document.save(file.toFile());
        }

        assertThatThrownBy(() -> parser.parse(file))
                .isInstanceOf(DocumentParseException.class)
                .hasMessageContaining("扫描件");
    }
}
