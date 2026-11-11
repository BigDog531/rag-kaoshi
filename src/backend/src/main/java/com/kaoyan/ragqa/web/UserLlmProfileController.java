package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.service.UserLlmProfileService;
import com.kaoyan.ragqa.web.auth.AuthUser;
import com.kaoyan.ragqa.web.auth.CurrentUser;
import com.kaoyan.ragqa.web.dto.LlmProfileRequest;
import com.kaoyan.ragqa.web.dto.LlmProfileResponse;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 多模型档案管理：每个用户只能看到/改自己的档案。 */
@RestController
@RequestMapping("/api/llm/models")
public class UserLlmProfileController {

    private final UserLlmProfileService profileService;

    public UserLlmProfileController(UserLlmProfileService profileService) {
        this.profileService = profileService;
    }

    @GetMapping
    public List<LlmProfileResponse> list(@CurrentUser AuthUser user) {
        return profileService.list(user.id());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public LlmProfileResponse create(@CurrentUser AuthUser user,
                                     @RequestBody LlmProfileRequest request) {
        return profileService.create(user.id(), request);
    }

    @PutMapping("/{id}")
    public LlmProfileResponse update(@CurrentUser AuthUser user,
                                     @PathVariable Long id,
                                     @RequestBody LlmProfileRequest request) {
        return profileService.update(user.id(), id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@CurrentUser AuthUser user, @PathVariable Long id) {
        profileService.delete(user.id(), id);
    }

    @PutMapping("/{id}/default")
    public LlmProfileResponse setDefault(@CurrentUser AuthUser user, @PathVariable Long id) {
        return profileService.setDefault(user.id(), id);
    }
}
