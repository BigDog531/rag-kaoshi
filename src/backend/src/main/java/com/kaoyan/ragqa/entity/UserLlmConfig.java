package com.kaoyan.ragqa.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.Objects;

/**
 * 每用户的大模型配置：api_key 只存 AES-256-GCM 密文，页面只回掩码。
 * 主键就是 user_id（一对一）。
 */
@Entity
@Table(name = "user_llm_config")
public class UserLlmConfig {

    @Id
    @Column(name = "user_id")
    private Long userId;

    @Column(nullable = false, length = 50)
    private String provider;

    @Column(name = "base_url", nullable = false, length = 255)
    private String baseUrl;

    @Column(nullable = false, length = 100)
    private String model;

    @Column(name = "api_key_cipher", nullable = false, columnDefinition = "TEXT")
    private String apiKeyCipher;

    @Column(name = "api_key_masked", nullable = false, length = 64)
    private String apiKeyMasked;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public UserLlmConfig() {
    }

    public UserLlmConfig(Long userId, String provider, String baseUrl, String model,
                         String apiKeyCipher, String apiKeyMasked) {
        this.userId = userId;
        this.provider = provider;
        this.baseUrl = baseUrl;
        this.model = model;
        this.apiKeyCipher = apiKeyCipher;
        this.apiKeyMasked = apiKeyMasked;
    }

    @PrePersist
    @PreUpdate
    void touch() {
        updatedAt = Instant.now();
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public String getProvider() {
        return provider;
    }

    public void setProvider(String provider) {
        this.provider = provider;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public String getModel() {
        return model;
    }

    public void setModel(String model) {
        this.model = model;
    }

    public String getApiKeyCipher() {
        return apiKeyCipher;
    }

    public void setApiKeyCipher(String apiKeyCipher) {
        this.apiKeyCipher = apiKeyCipher;
    }

    public String getApiKeyMasked() {
        return apiKeyMasked;
    }

    public void setApiKeyMasked(String apiKeyMasked) {
        this.apiKeyMasked = apiKeyMasked;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof UserLlmConfig that)) return false;
        return Objects.equals(userId, that.userId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(userId);
    }
}
