package com.kaoyan.ragqa.service.quiz;

import java.util.List;

/**
 * 刷题范围维度推导：题目表不单独存学科/章节，这里从章节路径与来源文件名提取，
 * 写入 quiz_question.subject / chapter，供按科目、章节筛选与统计。
 *
 * 规则必须与 V19 迁移的回填 SQL 保持一致：
 *  - 学科：按关键词识别 408 四科，识别不到归「其他」；
 *  - 章节：取章节路径第一段，去掉「408 学科 · 」前缀与尾部括号说明；没有路径时退回文件名。
 */
public final class QuizSubjectSupport {

    public static final String OTHER_SUBJECT = "其他";
    public static final String UNCLASSIFIED_CHAPTER = "未分类";
    public static final List<String> SUBJECT_ORDER = List.of(
            "数据结构", "计算机组成原理", "操作系统", "计算机网络", OTHER_SUBJECT);
    private static final int MAX_SUBJECT = 50;
    private static final int MAX_CHAPTER = 300;

    private QuizSubjectSupport() {
    }

    public static String detectSubject(String chapterPath, String fileName) {
        String combined = nullToEmpty(chapterPath) + " " + nullToEmpty(fileName);
        if (combined.contains("数据结构")) {
            return "数据结构";
        }
        if (combined.contains("计算机组成原理") || combined.contains("组成原理")) {
            return "计算机组成原理";
        }
        if (combined.contains("操作系统")) {
            return "操作系统";
        }
        if (combined.contains("计算机网络") || combined.contains("计网")) {
            return "计算机网络";
        }
        return OTHER_SUBJECT;
    }

    public static String detectChapter(String chapterPath, String fileName) {
        if (chapterPath != null && !chapterPath.isBlank()) {
            String first = chapterPath.strip();
            int separator = first.indexOf(" > ");
            if (separator >= 0) {
                first = first.substring(0, separator);
            }
            first = first.replaceFirst("^408\\s+[^·]+·\\s*", "");
            int bracket = first.indexOf('（');
            if (bracket < 0) {
                bracket = first.indexOf('(');
            }
            if (bracket > 0) {
                first = first.substring(0, bracket);
            }
            first = first.strip();
            if (!first.isEmpty()) {
                return truncate(first, MAX_CHAPTER);
            }
        }
        String base = QuizSourceSupport.fileBaseName(fileName);
        return base.isEmpty() ? UNCLASSIFIED_CHAPTER : truncate(base, MAX_CHAPTER);
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }
}
