package com.kaoyan.ragqa.testonly;

import com.kaoyan.ragqa.entity.AppUser;
import com.kaoyan.ragqa.entity.enums.UserRole;
import com.kaoyan.ragqa.repository.AppUserRepository;
import com.kaoyan.ragqa.service.auth.PasswordHasher;

import java.util.UUID;

/**
 * 认证类测试自己造管理员，避免依赖开发库里真实 admin 的密码。
 * 配合 {@code @Transactional} 测试，方法结束后用户自动回滚。
 */
public final class TestAuthUsers {

    public static final String PASSWORD = "test-admin-pass-123";

    private TestAuthUsers() {
    }

    public static AppUser createAdmin(AppUserRepository repository, PasswordHasher hasher) {
        String username = "test_admin_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        return repository.save(new AppUser(username, hasher.hash(PASSWORD), "测试管理员", UserRole.ADMIN));
    }
}
