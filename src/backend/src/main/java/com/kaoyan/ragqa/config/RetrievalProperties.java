package com.kaoyan.ragqa.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 检索参数：Top-K、相似度阈值与相邻块扩展全部走配置，不在代码里写魔法数字。
 * min-similarity 的最终值由真实语料的人工检索用例校准（见 docs/人工测试指南 T17）。
 *
 * 相邻块扩展（2026-11-10）：分块会把连续推导切在块边界上，只喂命中块会让模型
 * 看不到前因后果。命中后把前后邻居一起取出来，用普通索引查，不重建向量索引。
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
        int multiQuestionMaxParts) {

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
    }

    /** 扩展开关：显式关闭、半径 0 或前 N 为 0 时不扩展。 */
    public boolean expansionEnabled() {
        return neighborExpand && neighborRadius > 0 && expandTopN > 0;
    }
}
