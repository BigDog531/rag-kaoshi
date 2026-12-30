package com.kaoyan.ragqa.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 检索参数：Top-K、相似度阈值与相邻块扩展全部走配置，不在代码里写魔法数字。
 * min-similarity 的最终值由真实语料的人工检索用例校准（见 docs/人工测试指南 T17）。
 *
 * 相邻块扩展（2026-11-10）：分块会把连续推导切在块边界上，只喂命中块会让模型
 * 看不到前因后果。命中后把前后邻居一起取出来，用普通索引查，不重建向量索引。
 *
 * 词面兜底（2026-12-30，D109）：块文本带章节标题路径，同文档的块共享前缀，
 * 向量分数会挤在一起；问题里出现 IPv4/CIDR 这类术语时，先用 ILIKE 把含该术语的块
 * 捞出来优先占 Top-K 名额。关掉开关即完全回到纯向量检索。
 */
@ConfigurationProperties(prefix = "app.retrieval")
public record RetrievalProperties(
        int topK,
        double minSimilarity,
        boolean neighborExpand,
        int neighborRadius,
        int expandTopN,
        int maxContextChunks,
        int multiQuestionTopK,
        int multiQuestionMaxParts,
        boolean lexicalFallbackEnabled,
        int lexicalTopK,
        int lexicalMaxTerms) {

    public RetrievalProperties {
        if (topK < 1 || topK > 50) {
            throw new IllegalArgumentException("app.retrieval.top-k 必须在 1..50 之间");
        }
        if (minSimilarity < 0 || minSimilarity > 1) {
            throw new IllegalArgumentException("app.retrieval.min-similarity 必须在 0..1 之间");
        }
        if (neighborRadius < 0 || neighborRadius > 2) {
            throw new IllegalArgumentException("app.retrieval.neighbor-radius 必须在 0..2 之间");
        }
        if (expandTopN < 0 || expandTopN > topK) {
            throw new IllegalArgumentException(
                    "app.retrieval.expand-top-n 必须在 0..top-k 之间");
        }
        if (maxContextChunks < topK || maxContextChunks > 50) {
            throw new IllegalArgumentException(
                    "app.retrieval.max-context-chunks 必须在 top-k..50 之间");
        }
        if (multiQuestionTopK < 1 || multiQuestionTopK > topK) {
            throw new IllegalArgumentException(
                    "app.retrieval.multi-question-top-k 必须在 1..top-k 之间");
        }
        if (multiQuestionMaxParts < 2 || multiQuestionMaxParts > 10) {
            throw new IllegalArgumentException(
                    "app.retrieval.multi-question-max-parts 必须在 2..10 之间");
        }
        if (lexicalTopK < 0 || lexicalTopK > 50) {
            throw new IllegalArgumentException(
                    "app.retrieval.lexical-top-k 必须在 0..50 之间");
        }
        if (lexicalMaxTerms < 0 || lexicalMaxTerms > 5) {
            throw new IllegalArgumentException(
                    "app.retrieval.lexical-max-terms 必须在 0..5 之间");
        }
    }

    /** 词面兜底是否真的生效：开关开着、名额与术语上限都大于 0 才算。 */
    public boolean lexicalFallbackActive() {
        return lexicalFallbackEnabled && lexicalTopK > 0 && lexicalMaxTerms > 0;
    }

    /** 扩展开关：显式关闭、半径 0 或前 N 为 0 时不扩展。 */
    public boolean expansionEnabled() {
        return neighborExpand && neighborRadius > 0 && expandTopN > 0;
    }
}
