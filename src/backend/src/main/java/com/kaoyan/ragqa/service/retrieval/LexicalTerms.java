package com.kaoyan.ragqa.service.retrieval;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 从问题里抽「术语型」检索词，供词面兜底检索使用（D109）。
 *
 * 只抽含拉丁字母的连续片段（IPv4 / CIDR / CSMA / TCP / TTL / HTTP……）：
 * 这类词歧义最少，问法再口语化也会原样出现；中文概念词交给向量语义，
 * 硬切中文容易切出「什么」「具体」这类无意义片段，反而往上下文里塞噪声。
 * 单字母、常见英文停用词直接丢掉，最多只带 {@code maxTerms} 个。
 */
public final class LexicalTerms {

    /** 拉丁片段：首字符必须是字母，随后允许字母数字与 + # . _ -，总长 2..20。 */
    private static final Pattern TERM = Pattern.compile("[A-Za-z][A-Za-z0-9+#._-]{1,19}");

    /** 英文提问里常见的无信息词，命中就跳过，避免把 what/is/the 当术语去捞资料。 */
    private static final Set<String> STOP_WORDS = Set.of(
            "a", "an", "the", "is", "are", "was", "were", "of", "and", "or", "to", "in", "on",
            "for", "with", "at", "by", "what", "which", "how", "why", "when", "where", "who",
            "do", "does", "did", "can", "could", "should", "would", "please", "tell", "me",
            "about", "it", "its", "this", "that", "these", "those", "and/or");

    private LexicalTerms() {
    }

    /**
     * 按出现顺序抽术语并做大小写不敏感去重；返回值保留原写法（资料里多为 IPv4、CSMA 这种）。
     *
     * @param maxTerms 最多返回几个；小于等于 0 时返回空列表（等于关掉词面兜底）
     */
    public static List<String> extract(String query, int maxTerms) {
        if (query == null || query.isBlank() || maxTerms <= 0) {
            return List.of();
        }
        Map<String, String> unique = new LinkedHashMap<>();
        Matcher matcher = TERM.matcher(query);
        while (matcher.find() && unique.size() < maxTerms) {
            String term = matcher.group();
            if (term.length() < 2) {
                continue;
            }
            String lower = term.toLowerCase(Locale.ROOT);
            if (STOP_WORDS.contains(lower)) {
                continue;
            }
            unique.putIfAbsent(lower, term);
        }
        return List.copyOf(unique.values());
    }
}
