package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.entity.AppUser;
import com.kaoyan.ragqa.repository.AppUserRepository;
import com.kaoyan.ragqa.service.UserAdminService;
import com.kaoyan.ragqa.service.auth.PasswordHasher;
import com.kaoyan.ragqa.testonly.TestAuthUsers;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 管理员开户闭环：普通用户 403、建号、重置密码（旧会话失效）、停用（立即踢下线且不能再登录）。
 * 测试方法带事务，结束时回滚，不污染开发库里的用户表。
 */
@SpringBootTest(properties = {"app.auth.enabled=true", "app.rate-limit.enabled=false"})
@AutoConfigureMockMvc
@Transactional
class AdminUserControllerTest {

    private static final String COOKIE_NAME = "RAG_SESSION";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserAdminService userAdminService;

    @Autowired
    private AppUserRepository userRepository;

    @Autowired
    private PasswordHasher passwordHasher;

    private AppUser admin;

    @BeforeEach
    void setUp() {
        admin = TestAuthUsers.createAdmin(userRepository, passwordHasher);
    }

    @Test
    void normalUserGets403OnAdminApi() throws Exception {
        String username = uniqueUsername("u");
        userAdminService.create(username, "password123", "普通用户");
        Cookie userCookie = login(username, "password123");

        mockMvc.perform(get("/api/admin/users").cookie(userCookie))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andExpect(jsonPath("$.message").value("只有管理员可以管理用户"));
    }

    @Test
    void adminCanCreateResetPasswordAndDisableUser() throws Exception {
        Cookie adminCookie = login(admin.getUsername(), TestAuthUsers.PASSWORD);
        String username = uniqueUsername("t");

        mockMvc.perform(post("/api/admin/users")
                        .cookie(adminCookie)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username
                                + "\",\"password\":\"password123\",\"displayName\":\"试用号\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.username").value(username))
                .andExpect(jsonPath("$.role").value("USER"))
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        AppUser created = userRepository.findByUsername(username).orElseThrow();
        assertThat(created.getPasswordHash()).isNotEqualTo("password123");

        mockMvc.perform(get("/api/admin/users").cookie(adminCookie))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(username)));

        Cookie userCookie = login(username, "password123");

        // 重置密码：旧会话立即失效，旧密码不能再登录，新密码可以
        mockMvc.perform(put("/api/admin/users/{id}/password", created.getId())
                        .cookie(adminCookie)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\":\"newpassword456\"}"))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/auth/me").cookie(userCookie))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"password123\"}"))
                .andExpect(status().isUnauthorized());

        Cookie newCookie = login(username, "newpassword456");

        // 停用：已登录会话下一次请求就 401，重新登录 403
        mockMvc.perform(put("/api/admin/users/{id}/status", created.getId())
                        .cookie(adminCookie)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"DISABLED\"}"))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/auth/me").cookie(newCookie))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"newpassword456\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("账号已被停用，请联系管理员"));
    }

    @Test
    void adminCannotDisableSelf() throws Exception {
        Cookie adminCookie = login(admin.getUsername(), TestAuthUsers.PASSWORD);

        mockMvc.perform(put("/api/admin/users/{id}/status", admin.getId())
                        .cookie(adminCookie)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"DISABLED\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("不能停用当前登录账号"));
    }

    private Cookie login(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        String setCookie = result.getResponse().getHeader(HttpHeaders.SET_COOKIE);
        assertThat(setCookie).isNotNull();
        String token = setCookie.substring(setCookie.indexOf('=') + 1, setCookie.indexOf(';'));
        return new Cookie(COOKIE_NAME, token);
    }

    private static String uniqueUsername(String prefix) {
        return prefix + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }
}
