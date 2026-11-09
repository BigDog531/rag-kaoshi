package com.kaoyan.ragqa.service.llm;

import com.kaoyan.ragqa.entity.UserLlmConfig;
import com.kaoyan.ragqa.repository.UserLlmConfigRepository;
import com.kaoyan.ragqa.service.security.ApiKeyCipher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * 按当前登录用户解析大模型配置。
 * 没有配置就返回 400，绝不回退到站点级 LLM_API_KEY——否则用户没配 Key 会悄悄花站长的额度。
 */
@Service
public class LlmConfigResolver {

    private final UserLlmConfigRepository configRepository;
    private final ApiKeyCipher cipher;

    public LlmConfigResolver(UserLlmConfigRepository configRepository, ApiKeyCipher cipher) {
        this.configRepository = configRepository;
        this.cipher = cipher;
    }

    @Transactional(readOnly = true)
    public LlmConfig resolve(Long userId) {
        UserLlmConfig config = configRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "请先在「API 设置」配置你自己的大模型 API Key"));
        try {
            String apiKey = cipher.decrypt(config.getApiKeyCipher());
            return new LlmConfig(config.getProvider(), config.getBaseUrl(),
                    apiKey, config.getModel(), null, null);
        }
        catch (IllegalStateException e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                    "无法解密你的 API Key（APP_SECRET_KEY 可能已变更），请在「API 设置」重新填写");
        }
    }
}
