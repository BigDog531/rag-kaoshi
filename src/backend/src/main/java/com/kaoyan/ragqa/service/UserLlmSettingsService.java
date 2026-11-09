package com.kaoyan.ragqa.service;

import com.kaoyan.ragqa.config.LlmProperties;
import com.kaoyan.ragqa.entity.UserLlmConfig;
import com.kaoyan.ragqa.repository.UserLlmConfigRepository;
import com.kaoyan.ragqa.service.security.ApiKeyCipher;
import com.kaoyan.ragqa.web.dto.LlmSettingsRequest;
import com.kaoyan.ragqa.web.dto.LlmSettingsResponse;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * 每用户的大模型配置：保存时加密 Key，读取时只回掩码。
 * apiKey 留空表示“只改地址/模型，不换 Key”，方便用户改 baseUrl 时不用重新粘贴密钥。
 */
@Service
public class UserLlmSettingsService {

    private final UserLlmConfigRepository configRepository;
    private final ApiKeyCipher cipher;
    private final LlmProperties defaults;

    public UserLlmSettingsService(UserLlmConfigRepository configRepository,
                                  ApiKeyCipher cipher,
                                  LlmProperties defaults) {
        this.configRepository = configRepository;
        this.cipher = cipher;
        this.defaults = defaults;
    }

    @Transactional(readOnly = true)
    public LlmSettingsResponse get(Long userId) {
        return configRepository.findById(userId)
                .map(this::toResponse)
                .orElseGet(() -> new LlmSettingsResponse(
                        defaults.provider(), defaults.baseUrl(), defaults.model(), null, false));
    }

    @Transactional
    public LlmSettingsResponse save(Long userId, LlmSettingsRequest request) {
        if (request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请求体不能为空");
        }
        String provider = requireText(request.provider(), "provider");
        String baseUrl = normalizeBaseUrl(request.baseUrl());
        String model = requireText(request.model(), "model");

        UserLlmConfig existing = configRepository.findById(userId).orElse(null);
        String encrypted;
        String masked;
        if (request.apiKey() != null && !request.apiKey().isBlank()) {
            String apiKey = request.apiKey().trim();
            encrypted = cipher.encrypt(apiKey);
            masked = ApiKeyCipher.mask(apiKey);
        }
        else if (existing != null) {
            encrypted = existing.getApiKeyCipher();
            masked = existing.getApiKeyMasked();
        }
        else {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "首次配置必须填写你自己的 API Key");
        }

        UserLlmConfig saved = configRepository.save(
                new UserLlmConfig(userId, provider, baseUrl, model, encrypted, masked));
        return toResponse(saved);
    }

    @Transactional
    public void clear(Long userId) {
        // 幂等：没配置过也返回成功，前端「清除」按钮不用先查再删
        configRepository.findById(userId).ifPresent(configRepository::delete);
    }

    private LlmSettingsResponse toResponse(UserLlmConfig config) {
        return new LlmSettingsResponse(config.getProvider(), config.getBaseUrl(),
                config.getModel(), config.getApiKeyMasked(), true);
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, field + " 不能为空");
        }
        return value.trim();
    }

    private static String normalizeBaseUrl(String value) {
        String url = requireText(value, "baseUrl");
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "baseUrl 必须以 http:// 或 https:// 开头");
        }
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        return url;
    }
}
