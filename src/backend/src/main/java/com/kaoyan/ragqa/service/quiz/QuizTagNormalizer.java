package com.kaoyan.ragqa.service.quiz;

import java.util.Set;
import java.util.regex.Pattern;

/**
 * 标签规范化：去掉章节编号、中英文之间补空格，并把目录级标签退回到更具体的章节名。
 * 只做确定性文本处理，不猜测语义；语义级归类留给一次性数据脚本。
 */
public final class QuizTagNormalizer {

    private static final Pattern CHAPTER_PREFIX = Pattern.compile("^第\\d+章\\s*");
    // 目录编号最多两位（5.4.1），并要求后面跟分隔符；避免把 802.11、3NF 开头的数字剥掉。
    private static final Pattern LEADING_NUMBER = Pattern.compile("^\\s*\\d{1,2}(?:\\.\\d{1,2})*[\\s.、：:]+");
    private static final Pattern CJK_THEN_ALNUM = Pattern.compile("([\\u4e00-\\u9fff])([A-Za-z0-9])");
    private static final Pattern ALNUM_THEN_CJK = Pattern.compile("([A-Za-z0-9])([\\u4e00-\\u9fff])");
    private static final Set<String> GENERIC_TAGS = Set.of("要点速查", "协议栈全景", "例题", "目录", "学习定位", "综合");

    private QuizTagNormalizer() {
    }

    public static String normalize(String rawTag, String chapterPath, String fileName) {
        String value = clean(rawTag);
        if (value.isEmpty() || isGeneric(value)) {
            String specific = lastSpecificSegment(chapterPath, fileName);
            if (!specific.isEmpty()) {
                value = specific;
            }
        }
        if (value.isEmpty()) {
            value = clean(QuizSourceSupport.tag(chapterPath, fileName));
        }
        return value.length() <= QuizSourceSupport.MAX_TAG
                ? value
                : value.substring(0, QuizSourceSupport.MAX_TAG);
    }

    static String clean(String value) {
        if (value == null) {
            return "";
        }
        String result = CHAPTER_PREFIX.matcher(value.strip()).replaceFirst("");
        result = LEADING_NUMBER.matcher(result).replaceFirst("");
        result = CJK_THEN_ALNUM.matcher(result).replaceAll("$1 $2");
        result = ALNUM_THEN_CJK.matcher(result).replaceAll("$1 $2");
        return result.replaceAll("\\s+", " ").strip();
    }

    private static boolean isGeneric(String value) {
        return GENERIC_TAGS.contains(value) || value.startsWith("例题");
    }

    /**
     * 泛化标签退回更具体的章节名：
     * 多级路径取最后一段；单级路径只有在不是文件名兜底时才采用，避免把 PDF 文件名当考点。
     */
    private static String lastSpecificSegment(String chapterPath, String fileName) {
        if (chapterPath == null || chapterPath.isBlank()) {
            return "";
        }
        if (chapterPath.contains(" > ")) {
            String[] segments = chapterPath.split(" > ");
            for (int i = segments.length - 1; i >= 0; i--) {
                String segment = clean(segments[i]);
                if (!segment.isEmpty() && !isGeneric(segment)) {
                    return segment;
                }
            }
            return "";
        }
        String single = clean(chapterPath);
        if (single.isEmpty() || isGeneric(single)) {
            return "";
        }
        return single.equals(clean(QuizSourceSupport.fileBaseName(fileName))) ? "" : single;
    }
}
