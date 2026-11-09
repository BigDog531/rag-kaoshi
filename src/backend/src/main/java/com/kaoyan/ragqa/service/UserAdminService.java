package com.kaoyan.ragqa.service;

import com.kaoyan.ragqa.entity.AppUser;
import com.kaoyan.ragqa.entity.enums.UserRole;
import com.kaoyan.ragqa.entity.enums.UserStatus;
import com.kaoyan.ragqa.repository.AppUserRepository;
import com.kaoyan.ragqa.repository.UserSessionRepository;
import com.kaoyan.ragqa.service.auth.AuthService;
import com.kaoyan.ragqa.service.auth.PasswordHasher;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 管理员开户：只做建号、重置密码、停用/启用，不开放自助注册。
 * 新建用户不复制任何知识库，天然从空白开始。
 */
@Service
public class UserAdminService {

    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[a-z0-9_-]{3,32}$");
    private static final int MIN_PASSWORD_BYTES = 8;
    private static final int MAX_PASSWORD_BYTES = 72;

    private final AppUserRepository userRepository;
    private final UserSessionRepository sessionRepository;
    private final PasswordHasher passwordHasher;

    public UserAdminService(AppUserRepository userRepository,
                            UserSessionRepository sessionRepository,
                            PasswordHasher passwordHasher) {
        this.userRepository = userRepository;
        this.sessionRepository = sessionRepository;
        this.passwordHasher = passwordHasher;
    }

    public List<AppUser> listAll() {
        return userRepository.findAll(Sort.by(Sort.Direction.ASC, "id"));
    }

    @Transactional
    public AppUser create(String rawUsername, String password, String displayName) {
        String username = AuthService.normalizeUsername(rawUsername);
        if (!USERNAME_PATTERN.matcher(username).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "用户名必须为 3-32 位小写字母、数字、下划线或短横线");
        }
        validatePassword(password);
        if (userRepository.existsByUsername(username)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "用户名已存在: " + username);
        }
        String name = displayName == null || displayName.isBlank() ? username : displayName.trim();
        AppUser user = new AppUser(username, passwordHasher.hash(password), name, UserRole.USER);
        return userRepository.save(user);
    }

    @Transactional
    public void resetPassword(Long userId, String password) {
        validatePassword(password);
        AppUser user = requireUser(userId);
        user.setPasswordHash(passwordHasher.hash(password));
        userRepository.save(user);
        // 改密后让旧会话全部失效，避免旧设备继续使用
        sessionRepository.deleteByUserId(userId);
    }

    @Transactional
    public void setStatus(Long userId, UserStatus status, Long currentUserId) {
        AppUser user = requireUser(userId);
        if (status == UserStatus.DISABLED) {
            if (user.getId().equals(currentUserId)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "不能停用当前登录账号");
            }
            sessionRepository.deleteByUserId(userId);
        }
        user.setStatus(status);
        userRepository.save(user);
    }

    private AppUser requireUser(Long userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "用户不存在: " + userId));
    }

    private static void validatePassword(String password) {
        if (password == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "密码不能为空");
        }
        int bytes = password.getBytes(StandardCharsets.UTF_8).length;
        if (bytes < MIN_PASSWORD_BYTES || bytes > MAX_PASSWORD_BYTES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "密码长度必须为 8-72 字节（BCrypt 上限）");
        }
    }
}
