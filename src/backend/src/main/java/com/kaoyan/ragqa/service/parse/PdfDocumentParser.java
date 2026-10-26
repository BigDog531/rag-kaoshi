package com.kaoyan.ragqa.service.parse;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Path;

/**
 * PDF 解析（PDFBox 3.x）：
 * - 3.x 删除了 PDDocument.load(...)，必须走 Loader.loadPDF(...)；
 * - PDDocument 必须 try-with-resources，关闭后不要再访问页面；
 * - 加密 PDF 直接失败，不引入 BouncyCastle；
 * - 扫描件抽不出文本，本阶段不支持 OCR。
 */
@Component
public class PdfDocumentParser implements DocumentParser {

    @Override
    public boolean supports(String extension) {
        return "pdf".equals(extension);
    }

    @Override
    public ParsedDocument parse(Path file) {
        try (PDDocument document = Loader.loadPDF(file.toFile())) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            String text = TextNormalizer.normalizePdfText(stripper.getText(document));
            if (text.isBlank()) {
                throw new DocumentParseException("未提取到文本，可能是扫描件（本阶段不支持 OCR）");
            }
            return new ParsedDocument(text, DocumentType.PDF);
        } catch (InvalidPasswordException e) {
            throw new DocumentParseException("PDF 已加密，无法解析", e);
        } catch (IOException e) {
            throw new DocumentParseException("PDF 读取失败或文件已损坏", e);
        }
    }
}
