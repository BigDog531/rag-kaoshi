package com.kaoyan.ragqa.service.security;

import com.kaoyan.ragqa.config.SecurityProperties;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * AES-256-GCM 加解密：往返、随机 IV、篡改检测、缺主密钥时失败关闭。
 */
class ApiKeyCipherTest {

    private static final String KEY_BASE64 = Base64.getEncoder().encodeToString(new byte[32]);

    private static ApiKeyCipher cipher() {
        return new ApiKeyCipher(new SecurityProperties(KEY_BASE64));
    }

    @Test
    void encryptThenDecryptReturnsOriginal() {
        ApiKeyCipher cipher = cipher();
        String plaintext = "sk-test-1234567890abcdef";

        String encrypted = cipher.encrypt(plaintext);

        assertThat(encrypted).isNotEqualTo(plaintext);
        assertThat(cipher.decrypt(encrypted)).isEqualTo(plaintext);
    }

    @Test
    void eachEncryptionUsesFreshIv() {
        ApiKeyCipher cipher = cipher();
        String plaintext = "sk-same-key";

        String first = cipher.encrypt(plaintext);
        String second = cipher.encrypt(plaintext);

        // 相同明文两次加密结果不同，证明 IV 是随机的，不是固定盐
        assertThat(first).isNotEqualTo(second);
        assertThat(cipher.decrypt(first)).isEqualTo(plaintext);
        assertThat(cipher.decrypt(second)).isEqualTo(plaintext);
    }

    @Test
    void tamperedCiphertextIsRejected() {
        ApiKeyCipher cipher = cipher();
        byte[] raw = Base64.getDecoder().decode(cipher.encrypt("sk-tamper-me"));
        raw[raw.length - 1] ^= 0x01;

        String tampered = Base64.getEncoder().encodeToString(raw);

        assertThatThrownBy(() -> cipher.decrypt(tampered))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("解密 API Key 失败");
    }

    @Test
    void missingMasterKeyFailsClosed() {
        ApiKeyCipher cipher = new ApiKeyCipher(new SecurityProperties(""));

        assertThat(cipher.isConfigured()).isFalse();
        assertThatThrownBy(() -> cipher.encrypt("sk-anything"))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("APP_SECRET_KEY");
    }

    @Test
    void maskKeepsOnlyPrefixAndSuffix() {
        assertThat(ApiKeyCipher.mask("sk-1234567890ab")).isEqualTo("sk-****90ab");
        assertThat(ApiKeyCipher.mask("short")).isEqualTo("****");
    }
}
