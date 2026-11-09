package com.kaoyan.ragqa.service.parse;

import org.apache.poi.sl.usermodel.Placeholder;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFGroupShape;
import org.apache.poi.xslf.usermodel.XSLFNotes;
import org.apache.poi.xslf.usermodel.XSLFPictureShape;
import org.apache.poi.xslf.usermodel.XSLFShape;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTable;
import org.apache.poi.xslf.usermodel.XSLFTableCell;
import org.apache.poi.xslf.usermodel.XSLFTableRow;
import org.apache.poi.xslf.usermodel.XSLFTextShape;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * PPTX → Markdown：一页一节（## 第 N 页：标题），正文、表格、演讲者备注进入该节；
 * 图片不解析，只在页末标注数量。靠 Markdown 标题实现「一页一节」，不新增分块器。
 */
@Component
public class PptxDocumentParser implements DocumentParser {

    /** 备注页里这些占位符是页码/缩略图/页眉页脚，不是老师写的内容。 */
    private static final Set<Placeholder> NOTES_META = EnumSet.of(
            Placeholder.SLIDE_NUMBER,
            Placeholder.SLIDE_IMAGE,
            Placeholder.HEADER,
            Placeholder.FOOTER,
            Placeholder.DATETIME);

    @Override
    public boolean supports(String extension) {
        return "pptx".equals(extension);
    }

    @Override
    public ParsedDocument parse(Path file) {
        try (InputStream in = Files.newInputStream(file);
             XMLSlideShow slideShow = new XMLSlideShow(in)) {
            StringBuilder out = new StringBuilder();
            boolean hasText = false;
            List<XSLFSlide> slides = slideShow.getSlides();
            for (int i = 0; i < slides.size(); i++) {
                SlideResult result = toMarkdown(slides.get(i), i + 1);
                if (!result.markdown().isBlank()) {
                    out.append(result.markdown());
                }
                hasText = hasText || result.hasText();
            }
            if (!hasText) {
                throw new DocumentParseException("未从 PPTX 提取到文本（可能整份是图片，本阶段不支持 OCR）");
            }
            return new ParsedDocument(out.toString().strip(), DocumentType.MARKDOWN);
        } catch (DocumentParseException e) {
            throw e;
        } catch (Exception e) {
            throw new DocumentParseException("PPTX 读取失败或文件已损坏（加密文件暂不支持）", e);
        }
    }

    private SlideResult toMarkdown(XSLFSlide slide, int pageNumber) {
        XSLFTextShape titleShape = findTitle(slide);
        String title = titleShape == null ? "" : cleanLine(titleShape.getText());

        SlideContent content = new SlideContent();
        for (XSLFShape shape : slide.getShapes()) {
            if (shape != titleShape) {
                collect(shape, content);
            }
        }

        boolean hasText = !title.isEmpty() || content.hasText;
        if (!hasText && content.images == 0) {
            return new SlideResult("", false);
        }

        StringBuilder out = new StringBuilder();
        out.append("## 第 ").append(pageNumber).append(" 页");
        if (!title.isEmpty()) {
            out.append('：').append(title);
        }
        out.append("\n\n");
        if (!content.blocks.isEmpty()) {
            out.append(String.join("\n\n", content.blocks)).append("\n\n");
        }

        List<String> notes = notesLines(slide);
        if (!notes.isEmpty()) {
            out.append("【备注】\n").append(String.join("\n", notes)).append("\n\n");
            hasText = true;
        }
        if (content.images > 0) {
            out.append("（本页含 ").append(content.images).append(" 张图片，图片内容未解析）\n\n");
        }
        return new SlideResult(out.toString(), hasText);
    }

    private static XSLFTextShape findTitle(XSLFSlide slide) {
        for (XSLFShape shape : slide.getShapes()) {
            if (shape instanceof XSLFTextShape textShape) {
                Placeholder type = textShape.getTextType();
                if (type == Placeholder.TITLE || type == Placeholder.CENTERED_TITLE) {
                    return textShape;
                }
            }
        }
        return null;
    }

    private static void collect(XSLFShape shape, SlideContent content) {
        if (shape instanceof XSLFTextShape textShape) {
            String text = cleanBlock(textShape.getText());
            if (!text.isEmpty()) {
                content.blocks.add(text);
                content.hasText = true;
            }
        } else if (shape instanceof XSLFTable table) {
            String markdown = tableToMarkdown(table);
            if (!markdown.isEmpty()) {
                content.blocks.add(markdown);
                content.hasText = true;
            }
        } else if (shape instanceof XSLFPictureShape) {
            content.images++;
        } else if (shape instanceof XSLFGroupShape group) {
            for (XSLFShape child : group.getShapes()) {
                collect(child, content);
            }
        }
    }

    private static List<String> notesLines(XSLFSlide slide) {
        XSLFNotes notes = slide.getNotes();
        if (notes == null) {
            return List.of();
        }
        List<String> lines = new ArrayList<>();
        for (XSLFShape shape : notes.getShapes()) {
            if (!(shape instanceof XSLFTextShape textShape)) {
                continue;
            }
            if (NOTES_META.contains(textShape.getTextType())) {
                continue;
            }
            String text = cleanBlock(textShape.getText());
            if (!text.isEmpty()) {
                lines.add(text);
            }
        }
        return lines;
    }

    private static String tableToMarkdown(XSLFTable table) {
        List<List<String>> rows = new ArrayList<>();
        for (XSLFTableRow row : table.getRows()) {
            List<String> cells = new ArrayList<>();
            for (XSLFTableCell cell : row.getCells()) {
                cells.add(cell.getText());
            }
            rows.add(cells);
        }
        boolean hasContent = rows.stream()
                .flatMap(List::stream)
                .anyMatch(value -> value != null && !value.isBlank());
        return hasContent ? MarkdownTable.toMarkdown(rows) : "";
    }

    /** 标题/单行文本：PPT 的软换行符 \u000B 和所有换行都压成空格。 */
    private static String cleanLine(String value) {
        if (value == null) {
            return "";
        }
        return value.replace('\u000B', ' ')
                .replaceAll("\\R", " ")
                .strip();
    }

    /** 正文/备注：保留换行，只把 PPT 的软换行符转成真换行。 */
    private static String cleanBlock(String value) {
        if (value == null) {
            return "";
        }
        return value.replace('\u000B', '\n')
                .replace("\r\n", "\n")
                .replace('\r', '\n')
                .strip();
    }

    private static final class SlideContent {
        private final List<String> blocks = new ArrayList<>();
        private int images;
        private boolean hasText;
    }

    private record SlideResult(String markdown, boolean hasText) {
    }
}
