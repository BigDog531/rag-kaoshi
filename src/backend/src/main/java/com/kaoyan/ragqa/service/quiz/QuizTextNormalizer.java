package com.kaoyan.ragqa.service.quiz;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.HexFormat;

/**
 * 出题校验用的文本归一化：NFKC 统一全角/半角，丢弃空白与标点，只保留字母、数字与汉字，再转小写。
 *
 * 两个用途：
 * 1) sourceQuote 与原文逐字比对：模型复制原文时常见的空格、换行、全角标点差异不应判成“编造”；
 * 2) 题干去重哈希：仅空格/标点不同的题干必须命中同一条唯一索引。
 *
 * 只做删除、不做重排，字符顺序不变，所以“必须连续出现”的约束仍然成立，
 * 不会把两段不相邻的话拼成一次命中。
 */
public final class QuizTextNormalizer {

    private QuizTextNormalizer() {
    }

    public static String normalize(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String nfkc = Normalizer.normalize(text, Normalizer.Form.NFKC);
        StringBuilder result = new StringBuilder(nfkc.length());
        nfkc.codePoints().forEach(codePoint -> {
            if (Character.isLetterOrDigit(codePoint)) {
                result.appendCodePoint(Character.toLowerCase(codePoint));
            }
        });
        return result.toString();
    }

    /** 归一化后的有效字符数：用来判断“引用至少 8 个字”，避免用标点凑长度。 */
    public static int effectiveLength(String text) {
        String normalized = normalize(text);
        return normalized.codePointCount(0, normalized.length());
    }

    /** 归一化后 needle 是否连续出现在 haystack 中；空引用永远不命中。 */
    public static boolean contains(String haystack, String quote) {
        String needle = normalize(quote);
        return !needle.isEmpty() && normalize(haystack).contains(needle);
    }

    public static String sha256Hex(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
        }
        catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("JVM 不支持 SHA-256", ex);
        }
    }

    /** 题干指纹：先归一化再哈希，标点/空格不同但内容相同的题干判为重复。 */
    public static String stemHash(String stem) {
        return sha256Hex(normalize(stem));
    }
}
