package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.entity.enums.UserStatus;
import com.kaoyan.ragqa.service.UserAdminService;
import com.kaoyan.ragqa.web.auth.AuthUser;
import com.kaoyan.ragqa.web.auth.CurrentUser;
import com.kaoyan.ragqa.web.dto.AdminCreateUserRequest;
import com.kaoyan.ragqa.web.dto.AdminUserResponse;
import com.kaoyan.ragqa.web.dto.ResetPasswordRequest;
import com.kaoyan.ragqa.web.dto.UpdateUserStatusRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/**
 * 管理员开户接口。管理员只管理账号，不能查看其他用户的知识库/会话/Key。
 */
@RestController
@RequestMapping("/api/admin/users")
public class AdminUserController {

    private final UserAdminService userAdminService;

    public AdminUserController(UserAdminService userAdminService) {
        this.userAdminService = userAdminService;
    }

    @GetMapping
    public List<AdminUserResponse> list(@CurrentUser AuthUser current) {
        requireAdmin(current);
        return userAdminService.listAll().stream().map(AdminUserResponse::from).toList();
    }

    @PostMapping
    public ResponseEntity<AdminUserResponse> create(@CurrentUser AuthUser current,
                                                    @RequestBody AdminCreateUserRequest request) {
        requireAdmin(current);
        return ResponseEntity.status(HttpStatus.CREATED).body(AdminUserResponse.from(
                userAdminService.create(request.username(), request.password(), request.displayName())));
    }

    @PutMapping("/{id}/password")
    public ResponseEntity<Void> resetPassword(@CurrentUser AuthUser current,
                                              @PathVariable Long id,
                                              @RequestBody ResetPasswordRequest request) {
        requireAdmin(current);
        userAdminService.resetPassword(id, request.password());
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/{id}/status")
    public ResponseEntity<Void> setStatus(@CurrentUser AuthUser current,
                                          @PathVariable Long id,
                                          @RequestBody UpdateUserStatusRequest request) {
        requireAdmin(current);
        UserStatus status;
        try {
            status = UserStatus.valueOf(request.status().toUpperCase());
        }
        catch (RuntimeException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "status 只能是 ACTIVE 或 DISABLED");
        }
        userAdminService.setStatus(id, status, current.id());
        return ResponseEntity.noContent().build();
    }

    private static void requireAdmin(AuthUser user) {
        if (!user.isAdmin()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "只有管理员可以管理用户");
        }
    }
}
