package com.kaoyan.ragqa.service.llm;

import com.kaoyan.ragqa.entity.LlmModelProfile;
import com.kaoyan.ragqa.repository.LlmModelProfileRepository;
import com.kaoyan.ragqa.service.security.ApiKeyCipher;
import com.kaoyan.ragqa.service.security.BaseUrlGuard;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * 按当前登录用户解析大模型配置。
 * 没有档案就 400，绝不回退到站点级 LLM_API_KEY——否则用户没配 Key 会悄悄花站长的额度。
 *
 * 每次解析都过一遍 BaseUrlGuard：档案保存时校验一次，真正出站前再校验一次，
 * 缓解 DNS rebinding（保存时域名解析到公网，调用时改指向内网）。
 */
@Service
public class LlmConfigResolver {

    private final LlmModelProfileRepository profileRepository;
    private final ApiKeyCipher cipher;
    private final BaseUrlGuard guard;

    public LlmConfigResolver(LlmModelProfileRepository profileRepository,
                             ApiKeyCipher cipher,
                             BaseUrlGuard guard) {
        this.profileRepository = profileRepository;
        this.cipher = cipher;
        this.guard = guard;
    }

    @Transactional(readOnly = true)
    public ResolvedLlmConfig resolve(Long userId) {
        return resolve(userId, null);
    }

    @Transactional(readOnly = true)
    public ResolvedLlmConfig resolve(Long userId, Long profileId) {
        LlmModelProfile profile = (profileId == null
                ? profileRepository.findDefault(userId)
                : profileRepository.findByIdAndUserId(profileId, userId))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        profileId == null
                                ? "请先在「API 设置」添加模型档案并填写你自己的大模型 API Key"
                                : "指定的模型档案不存在或不属于当前用户"));
        if (!profile.isEnabled()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "模型档案已停用: " + profile.getName());
        }
        guard.validate(profile.getBaseUrl());
        try {
            String apiKey = cipher.decrypt(profile.getApiKeyCipher());
            return new ResolvedLlmConfig(
                    profile.getId(),
                    profile.getName(),
                    new LlmConfig(profile.getProvider(), profile.getBaseUrl(),
                            apiKey, profile.getModel(), null, null),
                    profile.getInputPrice(),
                    profile.getOutputPrice());
        }
        catch (IllegalStateException e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                    "无法解密你的 API Key（APP_SECRET_KEY 可能已变更），请在「API 设置」重新填写");
        }
    }
}
