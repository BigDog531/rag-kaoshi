package com.kaoyan.ragqa.service.quiz;

/**
 * 从 chunk.raw_text 推导章节路径与标签。
 *
 * 现状：chunk 没有独立章节列。Markdown/DOCX/PPTX 的标题路径由 TextChunk.toRawText() 写在首行
 * （层级用 " > " 连接）；PDF 没有标题路径，首行是正文。这里按“首行是否像标题”做启发式判断，
 * 判断不成立就退回文件名，保证 chapter_path 永远有可展示的来源。
 */
public final class QuizSourceSupport {

    public static final int MAX_CHAPTER_PATH = 300;
    public static final int MAX_TAG = 100;
    public static final int MAX_EXCERPT = 2000;
    static final String FALLBACK_TAG = "综合";
    private static final int MAX_HEADING_LINE = 60;

    private QuizSourceSupport() {
    }

    public static String chapterPath(String rawText, String fileName) {
        String firstLine = firstLine(rawText);
        if (looksLikeHeadingPath(firstLine)) {
            return truncate(firstLine, MAX_CHAPTER_PATH);
        }
        String base = fileBaseName(fileName);
        return base.isEmpty() ? null : truncate(base, MAX_CHAPTER_PATH);
    }

    /** 标签取章节路径最后一段（最细的知识点层级）；没有章节时退回文件名。 */
    public static String tag(String chapterPath, String fileName) {
        if (chapterPath != null && !chapterPath.isBlank()) {
            String[] segments = chapterPath.split(" > ");
            for (int i = segments.length - 1; i >= 0; i--) {
                String segment = segments[i].strip();
                if (!segment.isEmpty()) {
                    return truncate(segment, MAX_TAG);
                }
            }
        }
        String base = fileBaseName(fileName);
        return base.isEmpty() ? FALLBACK_TAG : truncate(base, MAX_TAG);
    }

    /** 题目写入时保存的原文快照，超过 2000 字截断，避免单题占用过多空间。 */
    public static String excerpt(String rawText) {
        String value = rawText == null ? "" : rawText.strip();
        return value.length() <= MAX_EXCERPT ? value : value.substring(0, MAX_EXCERPT);
    }

    static String fileBaseName(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            return "";
        }
        String value = fileName.strip();
        int slash = Math.max(value.lastIndexOf('/'), value.lastIndexOf('\\'));
        if (slash >= 0) {
            value = value.substring(slash + 1);
        }
        int dot = value.lastIndexOf('.');
        if (dot > 0) {
            value = value.substring(0, dot);
        }
        return value.strip();
    }

    private static String firstLine(String rawText) {
        if (rawText == null || rawText.isBlank()) {
            return "";
        }
        String value = rawText.strip();
        int newline = value.indexOf('\n');
        return (newline < 0 ? value : value.substring(0, newline)).strip();
    }

    /**
     * 标题路径 vs PDF 正文首行：
     * - 含层级分隔符 " > " → 标题路径；
     * - 超过 60 字、或以句末标点/逗号/冒号结尾 → 正文，不是标题；
     * - 其余短行按标题处理（DOCX/PPTX 的单级标题本身就是短词）。
     */
    private static boolean looksLikeHeadingPath(String line) {
        if (line.isEmpty() || line.length() > MAX_HEADING_LINE) {
            return false;
        }
        if (line.contains(" > ")) {
            return true;
        }
        return !endsWithTextPunctuation(line);
    }

    private static boolean endsWithTextPunctuation(String line) {
        char last = line.charAt(line.length() - 1);
        return "。！？；：，、.!?;:,).）】」』".indexOf(last) >= 0;
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }
}
