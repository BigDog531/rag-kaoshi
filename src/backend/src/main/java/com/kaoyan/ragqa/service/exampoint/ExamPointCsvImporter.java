package com.kaoyan.ragqa.service.exampoint;

import com.kaoyan.ragqa.entity.enums.ExamPointImportance;
import com.kaoyan.ragqa.service.common.CsvRows;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 考点 CSV 解析：列顺序为「章节路径,考点,重要度,题型」，表头可选。
 *
 * 为什么不按正文入库（D45）：老师划的「了解/掌握/重点」是权重不是内容，
 * 切块后没有可检索的考点关键词，几乎不会被召回；结构化后才能驱动出题。
 *
 * 校验策略：整包先全部解析，任一行不合法就整包拒绝（带行号），
 * 避免「导入一半」后用户分不清库里的数据是完整还是残缺。
 */
public final class ExamPointCsvImporter {

    public static final int MAX_ROWS = 500;
    public static final int MAX_CHAPTER_PATH = 300;
    public static final int MAX_POINT_NAME = 200;
    public static final int MAX_SOURCE_NOTE = 200;

    /** 题型取值固定三档；顺序即输出顺序，便于去重与比较。 */
    public static final List<String> QUESTION_TYPES =
            List.of("SINGLE_CHOICE", "COMPREHENSIVE", "CALCULATION");

    private static final List<String> HEADER_NAMES =
            List.of("章节", "章节路径", "chapter", "chapterpath", "chapter_path");
    private static final Map<String, String> TYPE_ALIASES = typeAliases();

    private ExamPointCsvImporter() {
    }

    public record Draft(String chapterPath, String pointName,
                        ExamPointImportance importance, String questionTypes) {
    }

    public static List<Draft> parse(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            throw new IllegalArgumentException("CSV 文件为空");
        }
        String text = CsvRows.decode(bytes);
        if (!text.isEmpty() && text.charAt(0) == '\uFEFF') {
            text = text.substring(1);
        }
        List<List<String>> rows = CsvRows.parse(text);
        List<Draft> drafts = new ArrayList<>();
        Map<String, Integer> seen = new LinkedHashMap<>();
        boolean firstRecord = true;
        int recordNo = 0;
        for (List<String> row : rows) {
            if (CsvRows.isBlankRow(row)) {
                continue;
            }
            if (firstRecord) {
                firstRecord = false;
                if (isHeader(row)) {
                    continue;
                }
            }
            recordNo++;
            String chapterPath = CsvRows.cell(row, 0);
            String pointName = CsvRows.cell(row, 1);
            String importanceText = CsvRows.cell(row, 2);
            String typesText = CsvRows.cell(row, 3);

            if (chapterPath.isEmpty()) {
                throw new IllegalArgumentException("第 " + recordNo + " 条记录章节路径为空");
            }
            if (chapterPath.length() > MAX_CHAPTER_PATH) {
                throw new IllegalArgumentException(
                        "第 " + recordNo + " 条记录章节路径超过 " + MAX_CHAPTER_PATH + " 字");
            }
            if (pointName.isEmpty()) {
                throw new IllegalArgumentException("第 " + recordNo + " 条记录考点为空");
            }
            if (pointName.length() > MAX_POINT_NAME) {
                throw new IllegalArgumentException(
                        "第 " + recordNo + " 条记录考点超过 " + MAX_POINT_NAME + " 字");
            }
            ExamPointImportance importance = ExamPointImportance.parse(importanceText);
            if (importance == null) {
                throw new IllegalArgumentException(
                        "第 " + recordNo + " 条记录重要度「" + importanceText
                                + "」无法识别，只支持 了解 / 掌握 / 重点");
            }
            String questionTypes = parseQuestionTypes(typesText, recordNo);

            String key = chapterPath + "\u0000" + pointName;
            Integer previous = seen.putIfAbsent(key, recordNo);
            if (previous != null) {
                throw new IllegalArgumentException(
                        "第 " + recordNo + " 条记录与第 " + previous
                                + " 条重复（同一章节下的同一考点）");
            }
            drafts.add(new Draft(chapterPath, pointName, importance, questionTypes));
        }
        if (drafts.isEmpty()) {
            throw new IllegalArgumentException("CSV 里没有可导入的考点");
        }
        if (drafts.size() > MAX_ROWS) {
            throw new IllegalArgumentException("单次最多导入 " + MAX_ROWS + " 条考点");
        }
        return drafts;
    }

    /** 题型可多选：单选 / 综合 / 计算，用顿号、逗号、斜杠或空格分隔；空默认单选。 */
    static String parseQuestionTypes(String value, int recordNo) {
        if (value == null || value.isBlank()) {
            return "SINGLE_CHOICE";
        }
        boolean[] selected = new boolean[QUESTION_TYPES.size()];
        for (String part : value.split("[、,，/|;；\\s]+")) {
            if (part.isBlank()) {
                continue;
            }
            String type = resolveType(part);
            if (type == null) {
                throw new IllegalArgumentException(
                        "第 " + recordNo + " 条记录题型「" + part
                                + "」无法识别，只支持 单选 / 综合 / 计算");
            }
            selected[QUESTION_TYPES.indexOf(type)] = true;
        }
        List<String> result = new ArrayList<>();
        for (int i = 0; i < selected.length; i++) {
            if (selected[i]) {
                result.add(QUESTION_TYPES.get(i));
            }
        }
        return result.isEmpty() ? "SINGLE_CHOICE" : String.join(",", result);
    }

    private static String resolveType(String value) {
        String key = value.strip().toLowerCase().replace('-', '_');
        return TYPE_ALIASES.get(key);
    }

    private static Map<String, String> typeAliases() {
        Map<String, String> aliases = new LinkedHashMap<>();
        aliases.put("单选", "SINGLE_CHOICE");
        aliases.put("选择题", "SINGLE_CHOICE");
        aliases.put("单选选择题", "SINGLE_CHOICE");
        aliases.put("single_choice", "SINGLE_CHOICE");
        aliases.put("singlechoice", "SINGLE_CHOICE");
        aliases.put("综合", "COMPREHENSIVE");
        aliases.put("综合题", "COMPREHENSIVE");
        aliases.put("comprehensive", "COMPREHENSIVE");
        aliases.put("计算", "CALCULATION");
        aliases.put("计算题", "CALCULATION");
        aliases.put("calculation", "CALCULATION");
        return Map.copyOf(aliases);
    }

    private static boolean isHeader(List<String> row) {
        String first = CsvRows.cell(row, 0).toLowerCase().replace(" ", "");
        return HEADER_NAMES.contains(first);
    }

    public static boolean isValidQuestionTypes(String value) {
        if (value == null || value.isBlank()) {
            return false;
        }
        List<String> parts = List.of(value.split(","));
        return !parts.isEmpty() && parts.stream().allMatch(QUESTION_TYPES::contains);
    }
}
