package com.kaoyan.ragqa.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 问答缓存参数：两级缓存（精确哈希 + 问题向量相似）只用于首轮提问。
 * 阈值先用 0.95，交付前用 10 组同义问法校准，不拍脑袋。
 */
@ConfigurationProperties(prefix = "app.cache")
public record CacheProperties(
        boolean enabled,
        double similarityThreshold,
        int retentionDays) {

    public CacheProperties {
        if (similarityThreshold < 0.0 || similarityThreshold > 1.0) {
            throw new IllegalArgumentException("app.cache.similarity-threshold 必须在 0..1 之间");
        }
        if (retentionDays < 1 || retentionDays > 365) {
            throw new IllegalArgumentException("app.cache.retention-days 必须在 1..365 之间");
        }
    }
}
