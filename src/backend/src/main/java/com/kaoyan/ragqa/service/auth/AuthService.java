package com.kaoyan.ragqa.service.auth;

import com.kaoyan.ragqa.config.AuthProperties;
import com.kaoyan.ragqa.entity.AppUser;
import com.kaoyan.ragqa.entity.UserSession;
import com.kaoyan.ragqa.entity.enums.UserStatus;
import com.kaoyan.ragqa.repository.AppUserRepository;
import com.kaoyan.ragqa.repository.UserSessionRepository;
import com.kaoyan.ragqa.web.auth.AuthUser;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;

/**
 * 登录与会话管理：
 *   - 登录成功生成 32 字节随机 token，数据库只存 SHA-256
 *   - 会话过期/账号停用 → 401；账号被停用 → 登录时 403
 *   - last_seen 超过 1 小时才顺延，避免每个请求都写库
 */
@Service
public class AuthService {

    private static final Duration SLIDING_INTERVAL = Duration.ofHours(1);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final AppUserRepository userRepository;
    private final UserSessionRepository sessionRepository;
    private final PasswordHasher passwordHasher;
    private final AuthProperties properties;

    public AuthService(AppUserRepository userRepository,
                       UserSessionRepository sessionRepository,
                       PasswordHasher passwordHasher,
                       AuthProperties properties) {
        this.userRepository = userRepository;
        this.sessionRepository = sessionRepository;
        this.passwordHasher = passwordHasher;
        this.properties = properties;
    }

    public record LoginResult(String token, AuthUser user) {
    }

    @Transactional
    public LoginResult login(String rawUsername, String rawPassword) {
        String username = normalizeUsername(rawUsername);
        AppUser user = userRepository.findByUsername(username)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED, "用户名或密码错误"));
        if (user.getStatus() == UserStatus.DISABLED) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "账号已被停用，请联系管理员");
        }
        if (!passwordHasher.matches(rawPassword, user.getPasswordHash())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "用户名或密码错误");
        }

        sessionRepository.deleteByExpiresAtBefore(Instant.now());

        String token = newToken();
        Instant expiresAt = Instant.now().plus(Duration.ofDays(properties.sessionTtlDays()));
        sessionRepository.save(new UserSession(user.getId(), sha256(token), expiresAt));
        return new LoginResult(token, toAuthUser(user));
    }

    /**
     * 解析 Cookie 中的明文 token。返回 empty 表示未登录/已过期/账号停用。
     */
    @Transactional
    public Optional<AuthUser> resolve(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        Optional<UserSession> found = sessionRepository.findByTokenHash(sha256(token));
        if (found.isEmpty()) {
            return Optional.empty();
        }
        UserSession session = found.get();
        Instant now = Instant.now();
        if (!session.getExpiresAt().isAfter(now)) {
            sessionRepository.delete(session);
            return Optional.empty();
        }
        Optional<AppUser> user = userRepository.findById(session.getUserId());
        if (user.isEmpty() || user.get().getStatus() == UserStatus.DISABLED) {
            sessionRepository.delete(session);
            return Optional.empty();
        }
        if (session.getLastSeenAt().plus(SLIDING_INTERVAL).isBefore(now)) {
            session.setLastSeenAt(now);
            session.setExpiresAt(now.plus(Duration.ofDays(properties.sessionTtlDays())));
            sessionRepository.save(session);
        }
        return Optional.of(toAuthUser(user.get()));
    }

    @Transactional
    public void logout(String token) {
        if (token != null && !token.isBlank()) {
            sessionRepository.deleteByTokenHash(sha256(token));
        }
    }

    public static String normalizeUsername(String username) {
        return username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
    }

    public static AuthUser toAuthUser(AppUser user) {
        return new AuthUser(user.getId(), user.getUsername(),
                user.getDisplayName(), user.getRole());
    }

    private static String newToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        }
        catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM 不支持 SHA-256", e);
        }
    }
}
