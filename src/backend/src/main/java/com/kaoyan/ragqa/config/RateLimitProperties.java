package com.kaoyan.ragqa.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * 接口限流配置。阈值按"每分钟每 IP"计，单人自用调试可把 ai-per-minute 调大避免挡自己。
 *
 * <p>trusted-proxies：可信反向代理的 IP / CIDR 列表。只有直连来源落在这个列表里时，
 * 才解析 X-Forwarded-For 取真实客户端 IP；否则一律按直连 IP 限流，防止客户端伪造请求头绕过。
 * 默认 172.16.0.0/12 覆盖 Docker 默认网桥与 Compose 自定义网络（nginx 容器地址）。</p>
 */
@ConfigurationProperties(prefix = "app.rate-limit")
public record RateLimitProperties(
        boolean enabled,
        int defaultPerMinute,
        int aiPerMinute,
        int authPerMinute,
        int maxTrackedIps,
        List<String> trustedProxies) {

    public RateLimitProperties {
        if (defaultPerMinute <= 0 || aiPerMinute <= 0 || authPerMinute <= 0) {
            throw new IllegalArgumentException("限流速率必须大于 0");
        }
        if (maxTrackedIps < 100) {
            throw new IllegalArgumentException("maxTrackedIps 不能小于 100");
        }
        trustedProxies = trustedProxies == null ? List.of() : List.copyOf(trustedProxies);
    }
}
