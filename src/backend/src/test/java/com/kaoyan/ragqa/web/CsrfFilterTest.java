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

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * CSRF 双提交 Cookie：登录下发 token，写请求必须带同值请求头。
 * 这份测试单独打开 app.csrf.enabled，其余接口测试默认关闭。
 */
@SpringBootTest(properties = {
        "app.auth.enabled=true",
        "app.rate-limit.enabled=false",
        "app.csrf.enabled=true"})
@AutoConfigureMockMvc
@Transactional
class CsrfFilterTest {

    private static final String SESSION_COOKIE = "RAG_SESSION";
    private static final String CSRF_COOKIE = "XSRF-TOKEN";
    private static final String CSRF_HEADER = "X-XSRF-TOKEN";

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
    void loginIssuesCsrfCookie() throws Exception {
        MvcResult login = login();

        Cookie csrf = login.getResponse().getCookie(CSRF_COOKIE);
        assertThat(csrf).isNotNull();
        assertThat(csrf.getValue()).isNotBlank();
        // 前端必须能读到 token，所以不能是 HttpOnly
        String setCookie = login.getResponse().getHeaders(HttpHeaders.SET_COOKIE).stream()
                .filter(value -> value.startsWith(CSRF_COOKIE + "="))
                .findFirst()
                .orElseThrow();
        assertThat(setCookie).doesNotContain("HttpOnly");
    }

    @Test
    void writeWithoutCsrfHeaderIsRejected() throws Exception {
        MvcResult login = login();

        mockMvc.perform(post("/api/knowledge-bases")
                        .cookie(sessionCookie(login))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"csrf-no-header\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"))
                .andExpect(jsonPath("$.message").value("CSRF 校验失败，请刷新页面后重试"));
    }

    @Test
    void writeWithMismatchedHeaderIsRejected() throws Exception {
        MvcResult login = login();

        mockMvc.perform(post("/api/knowledge-bases")
                        .cookie(sessionCookie(login), csrfCookie(login))
                        .header(CSRF_HEADER, "not-the-same-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"csrf-wrong-header\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void writeWithMatchingHeaderIsAllowed() throws Exception {
        MvcResult login = login();
        String name = "csrf-" + UUID.randomUUID();

        mockMvc.perform(post("/api/knowledge-bases")
                        .cookie(sessionCookie(login), csrfCookie(login))
                        .header(CSRF_HEADER, csrfCookie(login).getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value(name));
    }

    @Test
    void readRequestDoesNotNeedCsrfHeader() throws Exception {
        MvcResult login = login();

        mockMvc.perform(get("/api/knowledge-bases").cookie(sessionCookie(login)))
                .andExpect(status().isOk());
    }

    @Test
    void meBackfillsCsrfCookieForOldSession() throws Exception {
        MvcResult login = login();

        // 只带会话 Cookie，模拟升级前登录、还没有 XSRF-TOKEN 的旧浏览器
        MvcResult me = mockMvc.perform(get("/api/auth/me").cookie(sessionCookie(login)))
                .andExpect(status().isOk())
                .andReturn();

        assertThat(me.getResponse().getCookie(CSRF_COOKIE)).isNotNull();
    }

    @Test
    void logoutWithoutCsrfHeaderIsRejected() throws Exception {
        MvcResult login = login();

        mockMvc.perform(post("/api/auth/logout").cookie(sessionCookie(login), csrfCookie(login)))
                .andExpect(status().isForbidden());
    }

    private MvcResult login() throws Exception {
        return mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + admin.getUsername()
                                + "\",\"password\":\"" + TestAuthUsers.PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
    }

    private static Cookie sessionCookie(MvcResult login) {
        Cookie cookie = login.getResponse().getCookie(SESSION_COOKIE);
        assertThat(cookie).isNotNull();
        return cookie;
    }

    private static Cookie csrfCookie(MvcResult login) {
        Cookie cookie = login.getResponse().getCookie(CSRF_COOKIE);
        assertThat(cookie).isNotNull();
        return cookie;
    }
}
