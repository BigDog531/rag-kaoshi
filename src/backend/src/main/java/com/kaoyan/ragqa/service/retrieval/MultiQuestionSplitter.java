package com.kaoyan.ragqa.service.retrieval;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 多题识别：把「一次提交多道题」的输入按题号切开，供分组检索使用。
 *
 * 设计原则是「拆不准就不拆」：只有出现 ≥2 个行首题号时才拆，
 * 且每段长度必须达到下限，避免把公式编号、「1.」这类文本误当题目。
 * 纯函数、不依赖 Spring，便于单测覆盖边界。
 */
public final class MultiQuestionSplitter {

    /** 行首题号：题目 1 / 第 1 题 / 1. / 1、 / 1) / （1） / (1) */
    private static final Pattern QUESTION_MARKER = Pattern.compile(
            "^\\s*(?:题目\\s*\\d+|第\\s*\\d+\\s*题|\\d+\\s*[.、．)）]|（\\d+）|\\(\\d+\\))",
            Pattern.MULTILINE);

    /** 每段最少字符数：太短的段视为编号误判，并入相邻段而不是单独成题。 */
    private static final int MIN_PART_LENGTH = 15;

    private MultiQuestionSplitter() {
    }

    /**
     * @param question 原始提问
     * @param maxParts 最多拆成几段（≥2）；超过时前面的段单独成题，剩余全部并入最后一段
     * @return 若拆不出 ≥2 个有效题段，返回只含原问题的单元素列表
     */
    public static List<String> split(String question, int maxParts) {
        if (question == null || question.isBlank()) {
            return List.of();
        }
        String trimmed = question.trim();
        List<Integer> starts = new ArrayList<>();
        Matcher matcher = QUESTION_MARKER.matcher(trimmed);
        while (matcher.find()) {
            starts.add(matcher.start());
        }
        if (starts.size() < 2) {
            return List.of(trimmed);
        }

        // 题号前可能有一句引言（「帮我看看这几道题：」），并入第一段而不是丢弃
        String prefix = starts.get(0) > 0 ? trimmed.substring(0, starts.get(0)).trim() : "";
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < starts.size(); i++) {
            int from = starts.get(i);
            int to = i + 1 < starts.size() ? starts.get(i + 1) : trimmed.length();
            String part = trimmed.substring(from, to).trim();
            if (i == 0 && !prefix.isEmpty()) {
                part = prefix + "\n" + part;
            }
            if (part.length() >= MIN_PART_LENGTH) {
                parts.add(part);
            }
            else if (!parts.isEmpty()) {
                int last = parts.size() - 1;
                parts.set(last, parts.get(last) + "\n" + part);
            }
        }
        if (parts.size() < 2) {
            return List.of(trimmed);
        }
        if (parts.size() <= maxParts) {
            return List.copyOf(parts);
        }
        List<String> capped = new ArrayList<>(parts.subList(0, maxParts - 1));
        capped.add(String.join("\n", parts.subList(maxParts - 1, parts.size())));
        return List.copyOf(capped);
    }
}
