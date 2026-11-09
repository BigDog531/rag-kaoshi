package com.kaoyan.ragqa.web.auth;

import com.kaoyan.ragqa.config.AuthProperties;
import com.kaoyan.ragqa.config.CsrfProperties;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;

/**
 * CSRF 双提交 Cookie：服务端下发随机 token，浏览器写请求时把它放进请求头，
 * 两边一致才放行。攻击者从别的站点读不到 Cookie，因此伪造不了请求头。
 */
@Component
public class CsrfTokenService {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final CsrfProperties properties;
    private final AuthProperties authProperties;

    public CsrfTokenService(CsrfProperties properties, AuthProperties authProperties) {
        this.properties = properties;
        this.authProperties = authProperties;
    }

    public boolean enabled() {
        return properties.enabled();
    }

    public String headerName() {
        return properties.headerName();
    }

    public String newToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public String readToken(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (properties.cookieName().equals(cookie.getName())) {
                return cookie.getValue();
            }
        }
        return null;
    }

    /** 兼容升级前已登录的旧会话：/me 发现没有 token 时补发一次。 */
    public void ensureCookie(HttpServletRequest request, HttpServletResponse response) {
        if (!enabled() || readToken(request) != null) {
            return;
        }
        response.addHeader(HttpHeaders.SET_COOKIE,
                cookie(newToken(), Duration.ofDays(authProperties.sessionTtlDays())).toString());
    }

    public ResponseCookie cookie(String token, Duration maxAge) {
        return ResponseCookie.from(properties.cookieName(), token)
                // 前端必须能读出来放进请求头，所以这里不能 HttpOnly
                .httpOnly(false)
                .sameSite("Lax")
                .path("/")
                .maxAge(maxAge)
                .secure(authProperties.cookieSecure())
                .build();
    }

    public boolean matches(String cookieToken, String headerToken) {
        if (cookieToken == null || headerToken == null || cookieToken.isEmpty()) {
            return false;
        }
        return MessageDigest.isEqual(
                cookieToken.getBytes(StandardCharsets.UTF_8),
                headerToken.getBytes(StandardCharsets.UTF_8));
    }

    /** 没有会话 Cookie 的请求交给认证拦截器返回 401，避免误报成 CSRF 失败。 */
    public boolean hasSessionCookie(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return false;
        }
        for (Cookie cookie : cookies) {
            if (authProperties.cookieName().equals(cookie.getName())
                    && cookie.getValue() != null && !cookie.getValue().isBlank()) {
                return true;
            }
        }
        return false;
    }
}
