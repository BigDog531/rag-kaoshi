package com.kaoyan.ragqa.service;

import com.kaoyan.ragqa.config.LlmProperties;
import com.kaoyan.ragqa.entity.LlmModelProfile;
import com.kaoyan.ragqa.repository.LlmModelProfileRepository;
import com.kaoyan.ragqa.web.dto.LlmSettingsRequest;
import com.kaoyan.ragqa.web.dto.LlmSettingsResponse;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * F18 的「一对一 LLM 配置」兼容层：读写用户的默认档案。
 * 新代码用 /api/llm/models 管理多档案；这个类只保证旧前端/旧测试还能工作。
 */
@Service
public class UserLlmSettingsService {

    private final LlmModelProfileRepository profileRepository;
    private final UserLlmProfileService profileService;
    private final LlmProperties defaults;

    public UserLlmSettingsService(LlmModelProfileRepository profileRepository,
                                  UserLlmProfileService profileService,
                                  LlmProperties defaults) {
        this.profileRepository = profileRepository;
        this.profileService = profileService;
        this.defaults = defaults;
    }

    @Transactional(readOnly = true)
    public LlmSettingsResponse get(Long userId) {
        return profileRepository.findDefault(userId)
                .map(profile -> new LlmSettingsResponse(profile.getProvider(), profile.getBaseUrl(),
                        profile.getModel(), profile.getApiKeyMasked(), true))
                .orElseGet(() -> new LlmSettingsResponse(
                        defaults.provider(), defaults.baseUrl(), defaults.model(), null, false));
    }

    @Transactional
    public LlmSettingsResponse save(Long userId, LlmSettingsRequest request) {
        if (request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请求体不能为空");
        }
        profileService.saveAsDefault(userId, request.provider(), request.baseUrl(),
                request.model(), request.apiKey());
        return get(userId);
    }

    @Transactional
    public void clear(Long userId) {
        // 幂等：没配置过也返回成功
        profileService.clearDefault(userId);
    }
}
