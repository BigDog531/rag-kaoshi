package com.kaoyan.ragqa.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 服务端加密配置：secret-key 是 base64 编码的 32 字节 AES 主密钥，
 * 只来自环境变量 APP_SECRET_KEY，用于加密用户的大模型 API Key。
 */
@ConfigurationProperties(prefix = "app.security")
public record SecurityProperties(String secretKey) {

    public boolean hasSecretKey() {
        return secretKey != null && !secretKey.isBlank();
    }
}
