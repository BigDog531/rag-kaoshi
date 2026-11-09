package com.kaoyan.ragqa.service.security;

import com.kaoyan.ragqa.config.SecurityProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * 用户 API Key 的对称加密：
 *   - 算法 AES-256-GCM，自带完整性校验，密文被篡改会解密失败
 *   - 每次加密生成 12 字节随机 IV，密文格式 base64(iv || ciphertext || tag)
 *   - 主密钥只来自环境变量 APP_SECRET_KEY（base64 的 32 字节），不落库
 */
@Component
public class ApiKeyCipher {

    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final byte[] masterKey;

    public ApiKeyCipher(SecurityProperties properties) {
        this.masterKey = decodeKey(properties.secretKey());
    }

    public boolean isConfigured() {
        return masterKey != null;
    }

    public String encrypt(String plaintext) {
        byte[] key = requireKey();
        try {
            byte[] iv = new byte[IV_BYTES];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(TAG_BITS, iv));
            byte[] encrypted = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));

            byte[] payload = new byte[iv.length + encrypted.length];
            System.arraycopy(iv, 0, payload, 0, iv.length);
            System.arraycopy(encrypted, 0, payload, iv.length, encrypted.length);
            return Base64.getEncoder().encodeToString(payload);
        }
        catch (Exception e) {
            throw new IllegalStateException("加密 API Key 失败", e);
        }
    }

    public String decrypt(String ciphertext) {
        byte[] key = requireKey();
        try {
            byte[] payload = Base64.getDecoder().decode(ciphertext);
            if (payload.length <= IV_BYTES) {
                throw new IllegalArgumentException("密文长度非法");
            }
            byte[] iv = new byte[IV_BYTES];
            System.arraycopy(payload, 0, iv, 0, IV_BYTES);
            byte[] encrypted = new byte[payload.length - IV_BYTES];
            System.arraycopy(payload, IV_BYTES, encrypted, 0, encrypted.length);

            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(TAG_BITS, iv));
            return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
        }
        catch (Exception e) {
            throw new IllegalStateException("解密 API Key 失败：密文损坏或 APP_SECRET_KEY 已变更", e);
        }
    }

    /**
     * 页面只显示掩码，永不返回明文。
     */
    public static String mask(String apiKey) {
        if (apiKey == null || apiKey.length() < 8) {
            return "****";
        }
        return apiKey.substring(0, 3) + "****" + apiKey.substring(apiKey.length() - 4);
    }

    private byte[] requireKey() {
        if (masterKey == null) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                    "服务端未配置 APP_SECRET_KEY，暂时无法保存 API Key；请在 .env 设置后重启");
        }
        return masterKey;
    }

    private static byte[] decodeKey(String base64) {
        if (base64 == null || base64.isBlank()) {
            return null;
        }
        byte[] key;
        try {
            key = Base64.getDecoder().decode(base64.trim());
        }
        catch (IllegalArgumentException e) {
            throw new IllegalStateException("APP_SECRET_KEY 必须是 base64 字符串", e);
        }
        if (key.length != 32) {
            throw new IllegalStateException("APP_SECRET_KEY 解码后必须是 32 字节（AES-256）");
        }
        return key;
    }
}
