package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.service.UserLlmSettingsService;
import com.kaoyan.ragqa.web.auth.AuthUser;
import com.kaoyan.ragqa.web.auth.CurrentUser;
import com.kaoyan.ragqa.web.dto.LlmSettingsRequest;
import com.kaoyan.ragqa.web.dto.LlmSettingsResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 个人大模型配置：每个用户只能读写自己的配置，响应永不包含明文 Key。
 */
@RestController
@RequestMapping("/api/llm/settings")
public class UserLlmSettingsController {

    private final UserLlmSettingsService settingsService;

    public UserLlmSettingsController(UserLlmSettingsService settingsService) {
        this.settingsService = settingsService;
    }

    @GetMapping
    public LlmSettingsResponse get(@CurrentUser AuthUser user) {
        return settingsService.get(user.id());
    }

    @PutMapping
    public LlmSettingsResponse save(@CurrentUser AuthUser user,
                                    @RequestBody LlmSettingsRequest request) {
        return settingsService.save(user.id(), request);
    }

    @DeleteMapping
    public ResponseEntity<Void> clear(@CurrentUser AuthUser user) {
        settingsService.clear(user.id());
        return ResponseEntity.noContent().build();
    }
}
