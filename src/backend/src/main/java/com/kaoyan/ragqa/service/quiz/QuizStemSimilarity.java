package com.kaoyan.ragqa.service.quiz;

import java.util.HashSet;
import java.util.Set;

/**
 * 题干近似判重：去掉空白与标点后做字符二元组 Jaccard 相似度。
 *
 * 精确哈希只能挡住逐字相同的题干；模型换个语序、加个“下列关于”就会绕过。
 * 阈值 0.85 在「同考点换说法」与「不同考点」之间取折中，代价为零、结果可单测。
 * 数字序列不同的题干不算重复（IPv4 与 IPv6 是两道不同的题）。
 */
public final class QuizStemSimilarity {

    static final double NEAR_DUPLICATE_THRESHOLD = 0.85;

    private QuizStemSimilarity() {
    }

    public static boolean isNearDuplicate(String left, String right) {
        String a = normalize(left);
        String b = normalize(right);
        if (a.isEmpty() || b.isEmpty()) {
            return a.equals(b);
        }
        if (a.length() < 2 || b.length() < 2) {
            return a.equals(b);
        }
        // 数字序列不同视为不同考点：IPv4 与 IPv6、/24 与 /27 的题干几乎一样，
        // 但考的是两件事，按近似重复挡掉会白丢一道有效题。
        if (!digits(a).equals(digits(b))) {
            return false;
        }
        Set<String> gramsA = bigrams(a);
        Set<String> gramsB = bigrams(b);
        int intersection = 0;
        for (String gram : gramsA) {
            if (gramsB.contains(gram)) {
                intersection++;
            }
        }
        int union = gramsA.size() + gramsB.size() - intersection;
        return union > 0 && (double) intersection / union >= NEAR_DUPLICATE_THRESHOLD;
    }

    /** 只保留字母与数字（含中文），转小写；标点和空白不参与比较。 */
    static String normalize(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder builder = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                builder.append(Character.toLowerCase(c));
            }
        }
        return builder.toString();
    }

    private static String digits(String value) {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isDigit(c)) {
                builder.append(c);
            }
        }
        return builder.toString();
    }

    private static Set<String> bigrams(String value) {
        Set<String> grams = new HashSet<>(value.length());
        for (int i = 0; i + 1 < value.length(); i++) {
            grams.add(value.substring(i, i + 2));
        }
        return grams;
    }
}
