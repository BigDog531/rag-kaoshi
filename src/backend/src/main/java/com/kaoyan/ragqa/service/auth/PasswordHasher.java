package com.kaoyan.ragqa.service.auth;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * BCrypt 密码哈希：自带随机盐，同一个密码每次哈希结果不同。
 * BCrypt 只处理前 72 字节，注册/改密时先做长度校验。
 */
@Component
public class PasswordHasher {

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    public String hash(String rawPassword) {
        return encoder.encode(rawPassword);
    }

    public boolean matches(String rawPassword, String passwordHash) {
        if (passwordHash == null || passwordHash.isBlank() || "!".equals(passwordHash)) {
            return false;
        }
        try {
            return encoder.matches(rawPassword, passwordHash);
        }
        catch (IllegalArgumentException e) {
            return false;
        }
    }
}
