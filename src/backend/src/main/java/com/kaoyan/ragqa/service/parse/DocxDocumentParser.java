package com.kaoyan.ragqa.service.parse;

import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFStyle;
import org.apache.poi.xwpf.usermodel.XWPFStyles;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * DOCX → Markdown：Word 标题映射成 #~######，正文逐段输出，表格转管道表；
 * 图片不解析，只在所在节末尾标注数量。输出 Markdown 是为了复用 MarkdownTextSplitter 的
 * 标题切节与标题路径能力，不新增 DocumentType / 分块器。
 */
@Component
public class DocxDocumentParser implements DocumentParser {

    private static final Pattern HEADING_NAME =
            Pattern.compile("^(?:heading|标题)\\s*([1-6])$", Pattern.CASE_INSENSITIVE);
    private static final Pattern HEADING_STYLE_ID =
            Pattern.compile("^heading([1-6])$", Pattern.CASE_INSENSITIVE);

    @Override
    public boolean supports(String extension) {
        return "docx".equals(extension);
    }

    @Override
    public ParsedDocument parse(Path file) {
        try (InputStream in = Files.newInputStream(file);
             XWPFDocument document = new XWPFDocument(in)) {
            MarkdownResult result = toMarkdown(document);
            if (!result.hasText()) {
                throw new DocumentParseException("未从 DOCX 提取到文本（可能只有图片，本阶段不支持 OCR）");
            }
            return new ParsedDocument(result.text(), DocumentType.MARKDOWN);
        } catch (DocumentParseException e) {
            throw e;
        } catch (Exception e) {
            throw new DocumentParseException("DOCX 读取失败或文件已损坏", e);
        }
    }

    private MarkdownResult toMarkdown(XWPFDocument document) {
        StringBuilder out = new StringBuilder();
        XWPFStyles styles = document.getStyles();
        int sectionImages = 0;
        boolean hasText = false;

        for (IBodyElement element : document.getBodyElements()) {
            if (element instanceof XWPFParagraph paragraph) {
                String text = paragraph.getText().strip();
                int images = countImages(paragraph);
                if (text.isEmpty()) {
                    sectionImages += images;
                    continue;
                }

                int level = headingLevel(paragraph, styles);
                if (level > 0) {
                    appendImageMarker(out, sectionImages);
                    sectionImages = 0;
                    out.append("#".repeat(level)).append(' ').append(text).append("\n\n");
                } else {
                    sectionImages += images;
                    out.append(text).append("\n\n");
                }
                hasText = true;
            } else if (element instanceof XWPFTable table) {
                String markdown = tableToMarkdown(table);
                if (!markdown.isEmpty()) {
                    out.append(markdown).append("\n\n");
                    hasText = true;
                }
            }
        }
        appendImageMarker(out, sectionImages);
        return new MarkdownResult(out.toString().strip(), hasText);
    }

    /** 样式名优先（中英文 Word 都可能出现），再看样式大纲级别，最后用 styleId 兜底。 */
    private static int headingLevel(XWPFParagraph paragraph, XWPFStyles styles) {
        String styleId = paragraph.getStyleID();
        if (styleId == null || styleId.isBlank()) {
            return 0;
        }
        if (styles != null) {
            XWPFStyle style = styles.getStyle(styleId);
            if (style != null) {
                int byName = headingLevelFromName(style.getName());
                if (byName > 0) {
                    return byName;
                }
                int byOutline = outlineLevel(style);
                if (byOutline > 0) {
                    return byOutline;
                }
            }
        }
        Matcher matcher = HEADING_STYLE_ID.matcher(styleId.strip());
        return matcher.matches() ? Integer.parseInt(matcher.group(1)) : 0;
    }

    private static int headingLevelFromName(String name) {
        if (name == null || name.isBlank()) {
            return 0;
        }
        Matcher matcher = HEADING_NAME.matcher(name.strip());
        return matcher.matches() ? Integer.parseInt(matcher.group(1)) : 0;
    }

    private static int outlineLevel(XWPFStyle style) {
        var ctStyle = style.getCTStyle();
        if (ctStyle == null || ctStyle.getPPr() == null || ctStyle.getPPr().getOutlineLvl() == null) {
            return 0;
        }
        var value = ctStyle.getPPr().getOutlineLvl().getVal();
        if (value == null) {
            return 0;
        }
        int level = value.intValue() + 1;
        return level >= 1 && level <= 6 ? level : 0;
    }

    private static int countImages(XWPFParagraph paragraph) {
        int count = 0;
        for (XWPFRun run : paragraph.getRuns()) {
            count += run.getEmbeddedPictures().size();
        }
        return count;
    }

    private static void appendImageMarker(StringBuilder out, int count) {
        if (count > 0) {
            out.append("（本节含 ").append(count).append(" 张图片，图片内容未解析）\n\n");
        }
    }

    private static String tableToMarkdown(XWPFTable table) {
        List<List<String>> rows = new ArrayList<>();
        for (XWPFTableRow row : table.getRows()) {
            List<String> cells = new ArrayList<>();
            for (XWPFTableCell cell : row.getTableCells()) {
                cells.add(cell.getText());
            }
            rows.add(cells);
        }
        boolean hasContent = rows.stream()
                .flatMap(List::stream)
                .anyMatch(value -> value != null && !value.isBlank());
        return hasContent ? MarkdownTable.toMarkdown(rows) : "";
    }

    private record MarkdownResult(String text, boolean hasText) {
    }
}
