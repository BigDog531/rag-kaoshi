package com.kaoyan.ragqa.service.chunk;

import com.kaoyan.ragqa.config.ParseProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Markdown 分块：标题边界优先。
 * 先按标题栈切“节”，节内能整块放下就整块；超长再按段落/表格/代码块拆，最后才按句子硬切。
 * 边界细节：表格不拆表头、代码块不拆断行、标题路径过长截断。
 */
@Component
public class MarkdownTextSplitter implements TextSplitter {

    private static final Pattern HEADING = Pattern.compile("^(#{1,6})\\s+(.*)$");
    private static final Pattern FENCE = Pattern.compile("^\\s{0,3}(`{3,}|~{3,}).*$");
    private static final int MAX_HEADING_LEVELS = 7;
    private static final int MAX_HEADING_PATH = 200;
    private static final int MIN_BUDGET = 100;

    private final ParseProperties.Chunking config;

    public MarkdownTextSplitter(ParseProperties properties) {
        this.config = properties.chunk();
    }

    @Override
    public List<TextChunk> split(String text) {
        List<TextChunk> result = new ArrayList<>();
        for (Section section : sections(text)) {
            for (String chunk : chunkSection(section)) {
                result.add(new TextChunk(section.path(), chunk));
            }
        }
        return result;
    }

    /** 一次扫描切出所有“节”：标题栈 + 段落/表格/代码块。 */
    private List<Section> sections(String text) {
        List<Section> sections = new ArrayList<>();
        String[] headings = new String[MAX_HEADING_LEVELS];
        List<String> blocks = new ArrayList<>();
        StringBuilder paragraph = new StringBuilder();
        List<String> table = null;
        List<String> code = null;
        String fence = null;

        for (String line : SplitSupport.lines(text)) {
            if (fence != null) {
                code.add(line);
                if (line.strip().startsWith(fence)) {
                    blocks.add(String.join("\n", code));
                    code = null;
                    fence = null;
                }
                continue;
            }
            Matcher heading = HEADING.matcher(line);
            if (heading.matches()) {
                flushParagraph(paragraph, blocks);
                flushTable(table, blocks);
                table = null;
                sections.add(new Section(pathOf(headings), List.copyOf(blocks)));
                blocks.clear();
                int level = heading.group(1).length();
                headings[level] = heading.group(2).strip();
                Arrays.fill(headings, level + 1, headings.length, null);
                continue;
            }
            Matcher fenceMatch = FENCE.matcher(line);
            if (fenceMatch.matches()) {
                flushParagraph(paragraph, blocks);
                flushTable(table, blocks);
                table = null;
                fence = fenceMatch.group(1);
                code = new ArrayList<>();
                code.add(line);
                continue;
            }
            if (line.strip().startsWith("|")) {
                flushParagraph(paragraph, blocks);
                if (table == null) {
                    table = new ArrayList<>();
                }
                table.add(line);
                continue;
            }
            flushTable(table, blocks);
            table = null;
            if (line.isBlank()) {
                flushParagraph(paragraph, blocks);
            } else {
                if (paragraph.length() > 0) {
                    paragraph.append('\n');
                }
                paragraph.append(line);
            }
        }
        if (code != null) {
            blocks.add(String.join("\n", code));
        }
        flushParagraph(paragraph, blocks);
        flushTable(table, blocks);
        sections.add(new Section(pathOf(headings), List.copyOf(blocks)));
        return sections;
    }

    private List<String> chunkSection(Section section) {
        int budget = budgetFor(section.path());
        List<String> pieces = new ArrayList<>();
        for (String block : section.blocks()) {
            if (block.length() <= budget) {
                pieces.add(block);
            } else {
                pieces.addAll(splitOversized(block, budget));
            }
        }
        return SplitSupport.assemble(pieces, budget, config.overlapChars(), config.minChars());
    }

    /** 标题路径也占 chunk 长度，先扣掉它再算正文预算。 */
    private int budgetFor(String path) {
        int reserved = path.isEmpty() ? 0 : path.length() + 1;
        return Math.max(MIN_BUDGET, config.maxChars() - reserved);
    }

    private List<String> splitOversized(String block, int budget) {
        String firstLine = firstLine(block);
        if (firstLine.strip().startsWith("|")) {
            return splitTable(block, budget);
        }
        if (FENCE.matcher(firstLine).matches()) {
            return splitCode(block, budget);
        }
        return SplitSupport.splitBySentence(block, budget);
    }

    /** 超长表格按行拆，每块重复表头与分隔行，避免读者不知道列含义。 */
    private List<String> splitTable(String block, int budget) {
        List<String> lines = toLines(block);
        if (lines.size() < 3 || !isTableSeparator(lines.get(1))) {
            return SplitSupport.splitBySentence(block, budget);
        }
        String prefix = lines.get(0) + "\n" + lines.get(1);
        if (prefix.length() + 1 >= budget) {
            return SplitSupport.splitBySentence(block, budget);
        }
        List<String> result = new ArrayList<>();
        StringBuilder current = new StringBuilder(prefix);
        for (int i = 2; i < lines.size(); i++) {
            String row = lines.get(i);
            if (current.length() + 1 + row.length() <= budget) {
                current.append('\n').append(row);
            } else {
                result.add(current.toString());
                current.setLength(0);
                current.append(prefix).append('\n').append(row);
            }
        }
        result.add(current.toString());
        return result;
    }

    /** 超长代码块按行拆，每块保留围栏，尽量不拆断一行。 */
    private List<String> splitCode(String block, int budget) {
        List<String> lines = toLines(block);
        String first = lines.get(0);
        Matcher matcher = FENCE.matcher(first);
        String marker = matcher.matches() ? matcher.group(1) : "```";
        boolean closed = lines.size() > 1 && lines.get(lines.size() - 1).strip().startsWith(marker);
        String suffix = closed ? "\n" + lines.get(lines.size() - 1) : "";
        int bodyEnd = closed ? lines.size() - 1 : lines.size();

        List<String> result = new ArrayList<>();
        StringBuilder current = new StringBuilder(first);
        for (int i = 1; i < bodyEnd; i++) {
            String line = lines.get(i);
            if (current.length() > first.length() && current.length() + 1 + line.length() > budget) {
                result.add(current + suffix);
                current.setLength(0);
                current.append(first);
            }
            current.append('\n').append(line);
        }
        result.add(current + suffix);
        return result;
    }

    private static boolean isTableSeparator(String line) {
        String value = line.strip();
        if (value.indexOf('-') < 0) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c != '|' && c != '-' && c != ':' && c != ' ') {
                return false;
            }
        }
        return true;
    }

    private static List<String> toLines(String block) {
        List<String> lines = new ArrayList<>();
        block.lines().forEach(lines::add);
        return lines;
    }

    private static String firstLine(String block) {
        int index = block.indexOf('\n');
        return index < 0 ? block : block.substring(0, index);
    }

    private static void flushParagraph(StringBuilder paragraph, List<String> blocks) {
        if (paragraph.length() == 0) {
            return;
        }
        String value = paragraph.toString().strip();
        paragraph.setLength(0);
        if (!value.isEmpty()) {
            blocks.add(value);
        }
    }

    private static void flushTable(List<String> table, List<String> blocks) {
        if (table == null || table.isEmpty()) {
            return;
        }
        blocks.add(String.join("\n", table));
        table.clear();
    }

    private static String pathOf(String[] headings) {
        StringBuilder path = new StringBuilder();
        for (int level = 1; level < headings.length; level++) {
            if (headings[level] == null) {
                continue;
            }
            if (path.length() > 0) {
                path.append(" > ");
            }
            path.append(headings[level]);
        }
        return path.length() > MAX_HEADING_PATH ? path.substring(0, MAX_HEADING_PATH) : path.toString();
    }

    private record Section(String path, List<String> blocks) {
    }
}
