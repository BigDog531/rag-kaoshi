package com.kaoyan.ragqa.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 账号与登录态配置。
 */
@ConfigurationProperties(prefix = "app.auth")
public record AuthProperties(
        boolean enabled,
        int sessionTtlDays,
        String cookieName,
        boolean cookieSecure,
        String adminUsername,
        String adminPassword,
        boolean resetAdminPasswordOnStartup) {

    public AuthProperties {
        if (sessionTtlDays < 1) {
            throw new IllegalArgumentException("app.auth.session-ttl-days 必须 >= 1");
        }
        if (cookieName == null || cookieName.isBlank()) {
            cookieName = "RAG_SESSION";
        }
        if (adminUsername == null || adminUsername.isBlank()) {
            adminUsername = "admin";
        }
    }
}
