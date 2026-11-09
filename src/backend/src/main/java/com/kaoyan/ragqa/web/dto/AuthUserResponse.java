package com.kaoyan.ragqa.web.dto;

import com.kaoyan.ragqa.web.auth.AuthUser;

public record AuthUserResponse(Long id, String username, String displayName, String role) {

    public static AuthUserResponse from(AuthUser user) {
        return new AuthUserResponse(user.id(), user.username(),
                user.displayName(), user.role().name());
    }
}
