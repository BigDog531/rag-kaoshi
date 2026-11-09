package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.entity.AppUser;
import com.kaoyan.ragqa.repository.AppUserRepository;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 真实登录链路：Cookie 会话、401 统一错误体、退出后立即失效。
 * 注意：这份测试显式打开 app.auth.enabled，默认测试配置里它是关闭的。
 * 登录用测试自建的管理员，不依赖真实 admin 的密码。
 */
@SpringBootTest(properties = {"app.auth.enabled=true", "app.rate-limit.enabled=false"})
@AutoConfigureMockMvc
@Transactional
class AuthControllerTest {

    private static final String COOKIE_NAME = "RAG_SESSION";

    @Autowired
    private MockMvc mockMvc;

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
    void loginSetsHttpOnlyCookieAndMeReturnsCurrentUser() throws Exception {
        MvcResult login = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value(admin.getUsername()))
                .andExpect(jsonPath("$.role").value("ADMIN"))
                .andExpect(header().string(HttpHeaders.SET_COOKIE,
                        org.hamcrest.Matchers.allOf(
                                org.hamcrest.Matchers.containsString(COOKIE_NAME + "="),
                                org.hamcrest.Matchers.containsString("HttpOnly"),
                                org.hamcrest.Matchers.containsString("SameSite=Lax"))))
                .andReturn();

        mockMvc.perform(get("/api/auth/me").cookie(sessionCookie(login)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value(admin.getUsername()))
                .andExpect(jsonPath("$.displayName").value("测试管理员"));
    }

    @Test
    void wrongPasswordReturns401WithReadableMessage() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + admin.getUsername() + "\",\"password\":\"wrong-password\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"))
                .andExpect(jsonPath("$.message").value("用户名或密码错误"));
    }

    @Test
    void anonymousRequestIsRejectedWithUnifiedBody() throws Exception {
        mockMvc.perform(get("/api/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"))
                .andExpect(jsonPath("$.message").value("请先登录"))
                .andExpect(jsonPath("$.path").value("/api/auth/me"));
    }

    @Test
    void logoutInvalidatesSessionImmediately() throws Exception {
        MvcResult login = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginBody()))
                .andExpect(status().isOk())
                .andReturn();
        Cookie cookie = sessionCookie(login);

        mockMvc.perform(post("/api/auth/logout").cookie(cookie))
                .andExpect(status().isNoContent());

        // 同一个 token 再用就是未登录：证明服务端删了会话，而不是只清浏览器 Cookie
        mockMvc.perform(get("/api/auth/me").cookie(cookie))
                .andExpect(status().isUnauthorized());
    }

    private String loginBody() {
        return "{\"username\":\"" + admin.getUsername()
                + "\",\"password\":\"" + TestAuthUsers.PASSWORD + "\"}";
    }

    private static Cookie sessionCookie(MvcResult login) {
        String setCookie = login.getResponse().getHeader(HttpHeaders.SET_COOKIE);
        assertThat(setCookie).isNotNull();
        String token = setCookie.substring(setCookie.indexOf('=') + 1, setCookie.indexOf(';'));
        return new Cookie(COOKIE_NAME, token);
    }
}
