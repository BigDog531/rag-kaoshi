package com.kaoyan.ragqa.web.auth;

import com.kaoyan.ragqa.config.AuthProperties;
import com.kaoyan.ragqa.entity.enums.UserRole;
import com.kaoyan.ragqa.service.auth.AuthService;
import com.kaoyan.ragqa.web.dto.ApiErrorResponse;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

/**
 * 登录态拦截器：从 HttpOnly Cookie 取 token → 查会话 → 注入 AuthUser。
 * 未登录直接返回 401 JSON，不进入 Controller。
 */
@Component
public class AuthInterceptor implements HandlerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(AuthInterceptor.class);

    private final AuthService authService;
    private final AuthProperties properties;
    private final ObjectMapper objectMapper;

    public AuthInterceptor(AuthService authService,
                           AuthProperties properties,
                           ObjectMapper objectMapper) {
        this.authService = authService;
        this.properties = properties;
        this.objectMapper = objectMapper;
        AuthBypassGuard.verify(properties.enabled(), getClass().getClassLoader());
        if (!properties.enabled()) {
            log.warn("认证拦截器处于测试旁路模式：所有 /api/** 请求都会按 admin 身份处理");
        }
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws Exception {
        if (!properties.enabled()) {
            request.setAttribute(AuthUser.ATTRIBUTE,
                    new AuthUser(1L, "admin", "管理员", UserRole.ADMIN));
            return true;
        }
        String token = readToken(request);
        Optional<AuthUser> user = authService.resolve(token);
        if (user.isEmpty()) {
            writeUnauthorized(request, response);
            return false;
        }
        request.setAttribute(AuthUser.ATTRIBUTE, user.get());
        return true;
    }

    private String readToken(HttpServletRequest request) {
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

    private void writeUnauthorized(HttpServletRequest request, HttpServletResponse response)
            throws Exception {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        ApiErrorResponse body = ApiErrorResponse.of(401, "请先登录", request.getRequestURI());
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }
}
