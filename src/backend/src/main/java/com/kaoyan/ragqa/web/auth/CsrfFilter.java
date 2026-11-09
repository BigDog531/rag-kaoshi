package com.kaoyan.ragqa.web.auth;

import com.kaoyan.ragqa.config.CsrfProperties;
import com.kaoyan.ragqa.web.dto.ApiErrorResponse;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;

/**
 * 写请求的 CSRF 校验：Cookie 里的 XSRF-TOKEN 必须与请求头 X-XSRF-TOKEN 一致。
 *
 * <p>登录接口豁免（此时还没有 token）；带会话 Cookie 的 POST/PUT/PATCH/DELETE 才校验，
 * 未登录请求继续交给认证拦截器返回 401。</p>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class CsrfFilter extends OncePerRequestFilter {

    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");
    private static final String LOGIN_PATH = "/api/auth/login";

    private final CsrfProperties properties;
    private final CsrfTokenService tokenService;
    private final ObjectMapper objectMapper;

    public CsrfFilter(CsrfProperties properties, CsrfTokenService tokenService, ObjectMapper objectMapper) {
        this.properties = properties;
        this.tokenService = tokenService;
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !properties.enabled()
                || !request.getRequestURI().startsWith("/api/")
                || SAFE_METHODS.contains(request.getMethod())
                || LOGIN_PATH.equals(request.getRequestURI());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        if (!tokenService.hasSessionCookie(request)) {
            filterChain.doFilter(request, response);
            return;
        }

        String cookieToken = tokenService.readToken(request);
        String headerToken = request.getHeader(tokenService.headerName());
        if (tokenService.matches(cookieToken, headerToken)) {
            filterChain.doFilter(request, response);
            return;
        }
        writeForbidden(request, response);
    }

    private void writeForbidden(HttpServletRequest request, HttpServletResponse response) throws IOException {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        objectMapper.writeValue(response.getWriter(),
                ApiErrorResponse.of(403, "CSRF 校验失败，请刷新页面后重试", request.getRequestURI()));
    }
}
