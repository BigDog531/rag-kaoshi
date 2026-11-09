package com.kaoyan.ragqa.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 接口限流配置。阈值按"每分钟每 IP"计，单人自用调试可把 ai-per-minute 调大避免挡自己。
 */
@ConfigurationProperties(prefix = "app.rate-limit")
public record RateLimitProperties(
        boolean enabled,
        int defaultPerMinute,
        int aiPerMinute,
        int authPerMinute,
        int maxTrackedIps) {

    public RateLimitProperties {
        if (defaultPerMinute <= 0 || aiPerMinute <= 0 || authPerMinute <= 0) {
            throw new IllegalArgumentException("限流速率必须大于 0");
        }
        if (maxTrackedIps < 100) {
            throw new IllegalArgumentException("maxTrackedIps 不能小于 100");
        }
    }
}
