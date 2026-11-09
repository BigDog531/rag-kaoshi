package com.kaoyan.ragqa.service.auth;

import com.kaoyan.ragqa.config.AuthProperties;
import com.kaoyan.ragqa.config.SecurityProperties;
import com.kaoyan.ragqa.entity.AppUser;
import com.kaoyan.ragqa.entity.enums.UserRole;
import com.kaoyan.ragqa.repository.AppUserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdminBootstrapTest {

    private static final String FORCED_PASSWORD = "forced-test-pass";

    private final AppUserRepository repository = mock(AppUserRepository.class);
    private final PasswordHasher hasher = new PasswordHasher();
    private final SecurityProperties security =
            new SecurityProperties("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");

    @Test
    void keepsExistingPasswordByDefault() {
        AppUser admin = admin(hasher.hash("old-pass"));

        run(admin, false);

        assertThat(hasher.matches("old-pass", admin.getPasswordHash())).isTrue();
        assertThat(hasher.matches(FORCED_PASSWORD, admin.getPasswordHash())).isFalse();
        verify(repository, never()).save(admin);
    }

    @Test
    void initializesPlaceholderPassword() {
        AppUser admin = admin("!");

        run(admin, false);

        assertThat(hasher.matches(FORCED_PASSWORD, admin.getPasswordHash())).isTrue();
        verify(repository).save(admin);
    }

    @Test
    void forcesResetWhenSwitchEnabled() {
        AppUser admin = admin(hasher.hash("old-pass"));

        run(admin, true);

        assertThat(hasher.matches(FORCED_PASSWORD, admin.getPasswordHash())).isTrue();
        assertThat(hasher.matches("old-pass", admin.getPasswordHash())).isFalse();
        verify(repository).save(admin);
    }

    private void run(AppUser admin, boolean resetOnStartup) {
        when(repository.findByUsername("admin")).thenReturn(Optional.of(admin));
        AuthProperties properties = new AuthProperties(
                true, 30, "RAG_SESSION", false, "admin", FORCED_PASSWORD, resetOnStartup);
        new AdminBootstrap(repository, hasher, properties, security)
                .run(new DefaultApplicationArguments(new String[0]));
    }

    private static AppUser admin(String passwordHash) {
        return new AppUser("admin", passwordHash, "管理员", UserRole.ADMIN);
    }
}
