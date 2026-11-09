package com.kaoyan.ragqa.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * CSRF 双提交 Cookie 配置。
 *
 * <p>Cookie 名默认 XSRF-TOKEN（前端可读），请求头默认 X-XSRF-TOKEN。
 * 仅本地排障时可临时关闭。</p>
 */
@ConfigurationProperties(prefix = "app.csrf")
public record CsrfProperties(boolean enabled, String cookieName, String headerName) {

    public CsrfProperties {
        if (cookieName == null || cookieName.isBlank()) {
            cookieName = "XSRF-TOKEN";
        }
        if (headerName == null || headerName.isBlank()) {
            headerName = "X-XSRF-TOKEN";
        }
    }
}
