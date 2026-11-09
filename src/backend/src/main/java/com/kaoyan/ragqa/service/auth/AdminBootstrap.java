package com.kaoyan.ragqa.service.auth;

import com.kaoyan.ragqa.config.AuthProperties;
import com.kaoyan.ragqa.config.SecurityProperties;
import com.kaoyan.ragqa.entity.AppUser;
import com.kaoyan.ragqa.entity.enums.UserRole;
import com.kaoyan.ragqa.entity.enums.UserStatus;
import com.kaoyan.ragqa.repository.AppUserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 启动引导：只在管理员还没有密码时按 ADMIN_PASSWORD 初始化。
 *
 * <p>已有密码时默认不覆盖（管理员在页面上改过的密码能保留）；
 * 忘记密码时把 app.auth.reset-admin-password-on-startup 临时设为 true，
 * 重启一次即可用 ADMIN_PASSWORD 强制重置，之后再改回 false。</p>
 */
@Component
public class AdminBootstrap implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminBootstrap.class);

    private final AppUserRepository userRepository;
    private final PasswordHasher passwordHasher;
    private final AuthProperties authProperties;
    private final SecurityProperties securityProperties;

    public AdminBootstrap(AppUserRepository userRepository,
                          PasswordHasher passwordHasher,
                          AuthProperties authProperties,
                          SecurityProperties securityProperties) {
        this.userRepository = userRepository;
        this.passwordHasher = passwordHasher;
        this.authProperties = authProperties;
        this.securityProperties = securityProperties;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        AppUser admin = userRepository.findByUsername(authProperties.adminUsername())
                .orElseGet(this::findOrCreateSeededAdmin);
        boolean changed = false;
        if (!"admin".equals(admin.getUsername())) {
            admin.setUsername(authProperties.adminUsername());
            changed = true;
        }
        if (admin.getRole() != UserRole.ADMIN) {
            admin.setRole(UserRole.ADMIN);
            changed = true;
        }
        if (admin.getStatus() != UserStatus.ACTIVE) {
            admin.setStatus(UserStatus.ACTIVE);
            changed = true;
        }
        if (admin.getDisplayName() == null || admin.getDisplayName().isBlank()) {
            admin.setDisplayName("管理员");
            changed = true;
        }
        boolean passwordMissing = "!".equals(admin.getPasswordHash());
        boolean resetRequested = authProperties.resetAdminPasswordOnStartup();
        if (passwordMissing || resetRequested) {
            if (authProperties.adminPassword() != null && !authProperties.adminPassword().isBlank()) {
                admin.setPasswordHash(passwordHasher.hash(authProperties.adminPassword()));
                changed = true;
                log.info(resetRequested && !passwordMissing
                        ? "管理员账号 [{}] 密码已按 ADMIN_PASSWORD 强制重置（重置开关已打开）"
                        : "管理员账号 [{}] 已按 ADMIN_PASSWORD 初始化密码", admin.getUsername());
            }
            else if (passwordMissing) {
                log.warn("管理员账号 [{}] 尚未设置密码：请在 .env 设置 ADMIN_PASSWORD 后重启", admin.getUsername());
            }
        }
        else {
            log.info("管理员账号 [{}] 已有密码，跳过 ADMIN_PASSWORD 覆盖", admin.getUsername());
        }
        if (changed) {
            userRepository.save(admin);
        }
        if (!securityProperties.hasSecretKey()) {
            log.warn("APP_SECRET_KEY 未配置：用户将无法保存大模型 API Key（需要 base64 的 32 字节主密钥）");
        }
    }

    private AppUser findOrCreateSeededAdmin() {
        return userRepository.findById(1L).orElseGet(() -> {
            AppUser created = new AppUser("admin", "!", "管理员", UserRole.ADMIN);
            return userRepository.save(created);
        });
    }
}
