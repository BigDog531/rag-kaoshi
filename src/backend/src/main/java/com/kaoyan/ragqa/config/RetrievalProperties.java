package com.kaoyan.ragqa.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 检索参数：Top-K 与相似度阈值全部走配置，不在代码里写魔法数字。
 * min-similarity 的最终值由真实语料的人工检索用例校准（见 docs/人工测试指南 T17）。
 */
@ConfigurationProperties(prefix = "app.retrieval")
public record RetrievalProperties(int topK, double minSimilarity) {

    public RetrievalProperties {
        if (topK < 1 || topK > 50) {
            throw new IllegalArgumentException("app.retrieval.top-k 必须在 1..50 之间");
        }
        if (minSimilarity < 0 || minSimilarity > 1) {
            throw new IllegalArgumentException("app.retrieval.min-similarity 必须在 0..1 之间");
        }
    }
}
