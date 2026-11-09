package com.kaoyan.ragqa.web.auth;

import com.kaoyan.ragqa.entity.enums.UserRole;

/**
 * 当前登录用户：由 AuthInterceptor 解析 Cookie 后放入 request attribute，
 * 再由 CurrentUserArgumentResolver 注入 Controller。
 */
public record AuthUser(Long id, String username, String displayName, UserRole role) {

    public static final String ATTRIBUTE = AuthUser.class.getName();

    public boolean isAdmin() {
        return role == UserRole.ADMIN;
    }
}
