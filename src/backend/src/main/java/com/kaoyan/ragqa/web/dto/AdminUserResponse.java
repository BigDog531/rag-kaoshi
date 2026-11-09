package com.kaoyan.ragqa.web.dto;

import com.kaoyan.ragqa.entity.AppUser;

import java.time.Instant;

public record AdminUserResponse(
        Long id,
        String username,
        String displayName,
        String role,
        String status,
        Instant createdAt) {

    public static AdminUserResponse from(AppUser user) {
        return new AdminUserResponse(user.getId(), user.getUsername(), user.getDisplayName(),
                user.getRole().name(), user.getStatus().name(), user.getCreatedAt());
    }
}
