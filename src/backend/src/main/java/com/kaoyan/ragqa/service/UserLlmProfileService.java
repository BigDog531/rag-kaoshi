package com.kaoyan.ragqa.service;

import com.kaoyan.ragqa.entity.LlmModelProfile;
import com.kaoyan.ragqa.repository.LlmModelProfileRepository;
import com.kaoyan.ragqa.service.llm.LlmConnectivityTester;
import com.kaoyan.ragqa.service.security.ApiKeyCipher;
import com.kaoyan.ragqa.service.security.BaseUrlGuard;
import com.kaoyan.ragqa.web.dto.LlmProfileRequest;
import com.kaoyan.ragqa.web.dto.LlmProfileResponse;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.List;

/**
 * 模型档案：一个用户可以有多个，聊天时按 profileId 选；默认档案用于未指定时。
 * 约束：
 * - 名称在用户内唯一；
 * - 每个用户最多一个默认档案，默认档案不能直接删；
 * - Key 只进不出（响应只给掩码）；
 * - baseUrl 保存时过 SSRF 校验；
 * - 保存前真实调一次模型做连通性测试，配错当场拒绝，避免“存得下、用不了”。
 */
@Service
public class UserLlmProfileService {

    private static final String DEFAULT_NAME = "默认模型";

    private final LlmModelProfileRepository repository;
    private final ApiKeyCipher cipher;
    private final BaseUrlGuard guard;
    private final LlmConnectivityTester connectivityTester;

    public UserLlmProfileService(LlmModelProfileRepository repository,
                                 ApiKeyCipher cipher,
                                 BaseUrlGuard guard,
                                 LlmConnectivityTester connectivityTester) {
        this.repository = repository;
        this.cipher = cipher;
        this.guard = guard;
        this.connectivityTester = connectivityTester;
    }

    @Transactional(readOnly = true)
    public List<LlmProfileResponse> list(Long userId) {
        return repository.findAllOfUser(userId).stream().map(UserLlmProfileService::toResponse).toList();
    }

    @Transactional
    public LlmProfileResponse create(Long userId, LlmProfileRequest request) {
        Validated validated = validate(request, true);
        if (repository.existsByUserIdAndNameIgnoreCase(userId, validated.name())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "模型档案名称已存在: " + validated.name());
        }
        String apiKey = request.apiKey().trim();
        // 先探活再落库：Key 错 / 地址错时不会留下一个“看起来配好了”的档案
        connectivityTester.verify(validated.baseUrl(), apiKey, validated.model());

        LlmModelProfile profile = new LlmModelProfile();
        profile.setUserId(userId);
        profile.setName(validated.name());
        profile.setProvider(validated.provider());
        profile.setBaseUrl(validated.baseUrl());
        profile.setModel(validated.model());
        profile.setInputPrice(validated.inputPrice());
        profile.setOutputPrice(validated.outputPrice());
        // 第一个档案自动成为默认，省得用户建完还得再点一次
        profile.setDefault(repository.countByUserId(userId) == 0);
        profile.setApiKeyCipher(cipher.encrypt(apiKey));
        profile.setApiKeyMasked(ApiKeyCipher.mask(apiKey));
        return toResponse(repository.save(profile));
    }

    @Transactional
    public LlmProfileResponse update(Long userId, Long id, LlmProfileRequest request) {
        LlmModelProfile profile = requireOwned(userId, id);
        Validated validated = validate(request, false);
        if (repository.existsByUserIdAndNameIgnoreCaseAndIdNot(userId, validated.name(), id)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "模型档案名称已存在: " + validated.name());
        }
        // Key 留空表示沿用旧 Key；无论新旧，都用最终生效的配置探活
        String effectiveKey = effectiveApiKey(profile, request.apiKey());
        connectivityTester.verify(validated.baseUrl(), effectiveKey, validated.model());

        profile.setName(validated.name());
        profile.setProvider(validated.provider());
        profile.setBaseUrl(validated.baseUrl());
        profile.setModel(validated.model());
        profile.setInputPrice(validated.inputPrice());
        profile.setOutputPrice(validated.outputPrice());
        if (request.apiKey() != null && !request.apiKey().isBlank()) {
            String apiKey = request.apiKey().trim();
            profile.setApiKeyCipher(cipher.encrypt(apiKey));
            profile.setApiKeyMasked(ApiKeyCipher.mask(apiKey));
        }
        return toResponse(repository.save(profile));
    }

    @Transactional
    public void delete(Long userId, Long id) {
        LlmModelProfile profile = requireOwned(userId, id);
        if (profile.isDefault()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "默认档案不能删除，请先把其他档案设为默认");
        }
        repository.delete(profile);
    }

    @Transactional
    public LlmProfileResponse setDefault(Long userId, Long id) {
        LlmModelProfile profile = requireOwned(userId, id);
        repository.clearDefault(userId);
        profile.setDefault(true);
        return toResponse(repository.save(profile));
    }

    /**
     * 旧接口（/api/llm/settings）复用：没有默认档案时建一个名为“默认模型”的档案。
     * 这样 F18 的前端/测试不用一次性全部改掉。
     */
    @Transactional
    public LlmProfileResponse saveAsDefault(Long userId, String provider, String baseUrl,
                                            String model, String apiKey) {
        String normalizedUrl = normalizeBaseUrl(baseUrl);
        guard.validate(normalizedUrl);
        String providerValue = requireText(provider, "provider", 50);
        String modelValue = requireText(model, "model", 100);
        LlmModelProfile profile = repository.findDefault(userId).orElseGet(() -> {
            LlmModelProfile created = repository.findAllOfUserOrderById(userId).stream()
                    .filter(item -> DEFAULT_NAME.equals(item.getName()))
                    .findFirst().orElseGet(LlmModelProfile::new);
            created.setUserId(userId);
            created.setName(DEFAULT_NAME);
            if (created.getId() == null) {
                created.setDefault(repository.countByUserId(userId) == 0);
            }
            return created;
        });
        boolean hasNewKey = apiKey != null && !apiKey.isBlank();
        if (!hasNewKey && profile.getId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "首次配置必须填写你自己的 API Key");
        }
        String key = hasNewKey ? apiKey.trim() : effectiveApiKey(profile, null);
        connectivityTester.verify(normalizedUrl, key, modelValue);

        profile.setProvider(providerValue);
        profile.setBaseUrl(normalizedUrl);
        profile.setModel(modelValue);
        if (hasNewKey) {
            profile.setApiKeyCipher(cipher.encrypt(key));
            profile.setApiKeyMasked(ApiKeyCipher.mask(key));
        }
        LlmModelProfile saved = repository.save(profile);
        if (!saved.isDefault()) {
            repository.clearDefault(userId);
            saved.setDefault(true);
            saved = repository.save(saved);
        }
        return toResponse(saved);
    }

    @Transactional
    public void clearDefault(Long userId) {
        repository.findDefault(userId).ifPresent(repository::delete);
        // 删掉默认后把最早建的一个扶正，保证“有档案就有默认”
        if (repository.findDefault(userId).isEmpty()) {
            repository.findAllOfUserOrderById(userId).stream().findFirst().ifPresent(item -> {
                item.setDefault(true);
                repository.save(item);
            });
        }
    }

    public LlmModelProfile requireOwned(Long userId, Long id) {
        return repository.findByIdAndUserId(id, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "模型档案不存在: " + id));
    }

    public static LlmProfileResponse toResponse(LlmModelProfile profile) {
        return new LlmProfileResponse(
                profile.getId(), profile.getName(), profile.getProvider(), profile.getBaseUrl(),
                profile.getModel(), profile.getApiKeyMasked(), profile.getInputPrice(),
                profile.getOutputPrice(), profile.isEnabled(), profile.isDefault());
    }

    /** 请求里带新 Key 就用新的；留空则解密库里的旧 Key 用于探活。 */
    private String effectiveApiKey(LlmModelProfile profile, String requestedApiKey) {
        if (requestedApiKey != null && !requestedApiKey.isBlank()) {
            return requestedApiKey.trim();
        }
        if (profile.getApiKeyCipher() == null || profile.getApiKeyCipher().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "模型档案缺少 API Key，请重新填写");
        }
        try {
            return cipher.decrypt(profile.getApiKeyCipher());
        }
        catch (IllegalStateException e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                    "无法解密你的 API Key（APP_SECRET_KEY 可能已变更），请重新填写 Key");
        }
    }

    private Validated validate(LlmProfileRequest request, boolean requiresApiKey) {
        if (request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请求体不能为空");
        }
        String name = requireText(request.name(), "name", 50);
        String provider = requireText(request.provider(), "provider", 50);
        String model = requireText(request.model(), "model", 100);
        String baseUrl = normalizeBaseUrl(request.baseUrl());
        // 保存时就和调用时用同一套 SSRF 校验，避免“能存不能跑”的割裂
        guard.validate(baseUrl);
        if (requiresApiKey && (request.apiKey() == null || request.apiKey().isBlank())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "API Key 不能为空");
        }
        if (request.inputPrice() != null && request.inputPrice().signum() < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "输入价格不能为负数");
        }
        if (request.outputPrice() != null && request.outputPrice().signum() < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "输出价格不能为负数");
        }
        return new Validated(name, provider, baseUrl, model, request.inputPrice(), request.outputPrice());
    }

    static String normalizeBaseUrl(String value) {
        String url = requireText(value, "baseUrl", 255);
        String lower = url.toLowerCase();
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "baseUrl 必须以 http:// 或 https:// 开头");
        }
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        return url;
    }

    private static String requireText(String value, String field, int maxLength) {
        if (value == null || value.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, field + " 不能为空");
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    field + " 最长 " + maxLength + " 个字符");
        }
        return trimmed;
    }

    private record Validated(String name, String provider, String baseUrl, String model,
                             BigDecimal inputPrice, BigDecimal outputPrice) {
    }
}
