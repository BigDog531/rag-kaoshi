package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.config.AuthProperties;
import com.kaoyan.ragqa.service.auth.AuthService;
import com.kaoyan.ragqa.web.auth.AuthUser;
import com.kaoyan.ragqa.web.auth.CsrfTokenService;
import com.kaoyan.ragqa.web.auth.CurrentUser;
import com.kaoyan.ragqa.web.dto.AuthUserResponse;
import com.kaoyan.ragqa.web.dto.LoginRequest;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;

/**
 * 登录、退出、当前用户。不提供自助注册——账号只能由管理员创建。
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;
    private final AuthProperties properties;
    private final CsrfTokenService csrfTokenService;

    public AuthController(AuthService authService,
                          AuthProperties properties,
                          CsrfTokenService csrfTokenService) {
        this.authService = authService;
        this.properties = properties;
        this.csrfTokenService = csrfTokenService;
    }

    @PostMapping("/login")
    public ResponseEntity<AuthUserResponse> login(@RequestBody LoginRequest request) {
        AuthService.LoginResult result = authService.login(request.username(), request.password());
        Duration ttl = Duration.ofDays(properties.sessionTtlDays());
        ResponseCookie cookie = cookie(result.token(), ttl);
        ResponseEntity.BodyBuilder response = ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie.toString());
        if (csrfTokenService.enabled()) {
            response.header(HttpHeaders.SET_COOKIE,
                    csrfTokenService.cookie(csrfTokenService.newToken(), ttl).toString());
        }
        return response.body(AuthUserResponse.from(result.user()));
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest request) {
        authService.logout(readToken(request));
        ResponseCookie cookie = cookie("", Duration.ZERO);
        ResponseEntity.BodyBuilder response = ResponseEntity.status(HttpStatus.NO_CONTENT)
                .header(HttpHeaders.SET_COOKIE, cookie.toString());
        if (csrfTokenService.enabled()) {
            response.header(HttpHeaders.SET_COOKIE,
                    csrfTokenService.cookie("", Duration.ZERO).toString());
        }
        return response.build();
    }

    @GetMapping("/me")
    public AuthUserResponse me(@CurrentUser AuthUser user,
                               HttpServletRequest request,
                               HttpServletResponse response) {
        csrfTokenService.ensureCookie(request, response);
        return AuthUserResponse.from(user);
    }

    private ResponseCookie cookie(String value, Duration maxAge) {
        return ResponseCookie.from(properties.cookieName(), value)
                .httpOnly(true)
                .sameSite("Lax")
                .path("/")
                .maxAge(maxAge)
                .secure(properties.cookieSecure())
                .build();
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
}
