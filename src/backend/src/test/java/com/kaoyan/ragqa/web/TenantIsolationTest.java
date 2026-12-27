package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.entity.AppUser;
import com.kaoyan.ragqa.entity.ChatSession;
import com.kaoyan.ragqa.entity.Document;
import com.kaoyan.ragqa.entity.KnowledgeBase;
import com.kaoyan.ragqa.entity.enums.DocumentStatus;
import com.kaoyan.ragqa.repository.ChatSessionRepository;
import com.kaoyan.ragqa.repository.AppUserRepository;
import com.kaoyan.ragqa.repository.DocumentRepository;
import com.kaoyan.ragqa.repository.KnowledgeBaseRepository;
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
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 行级多租户隔离：B 拿着 A 的 kbId / documentId / sessionId 访问，一律 404。
 * 管理员也不是超级查看者，同样 404。
 * 测试带事务，结束时回滚，不污染开发库。
 */
@SpringBootTest(properties = {"app.auth.enabled=true", "app.rate-limit.enabled=false"})
@AutoConfigureMockMvc
@Transactional
class TenantIsolationTest {

    private static final String COOKIE_NAME = "RAG_SESSION";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserAdminService userAdminService;

    @Autowired
    private KnowledgeBaseRepository knowledgeBaseRepository;

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private ChatSessionRepository chatSessionRepository;

    @Autowired
    private AppUserRepository userRepository;

    @Autowired
    private com.kaoyan.ragqa.repository.ExamPointRepository examPointRepository;

    @Autowired
    private com.kaoyan.ragqa.repository.QuizRepository quizRepository;

    @Autowired
    private PasswordHasher passwordHasher;

    private AppUser admin;

    @BeforeEach
    void setUp() {
        admin = TestAuthUsers.createAdmin(userRepository, passwordHasher);
    }

    @Test
    void userCannotReadOrWriteAnotherUsersKnowledgeBase() throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String usernameA = "a" + suffix;
        String usernameB = "b" + suffix;
        userAdminService.create(usernameA, "password123", "用户A");
        userAdminService.create(usernameB, "password123", "用户B");

        Cookie cookieA = login(usernameA, "password123");
        Cookie cookieB = login(usernameB, "password123");
        Cookie adminCookie = login(admin.getUsername(), TestAuthUsers.PASSWORD);

        String kbName = "隔离测试-" + suffix;
        mockMvc.perform(post("/api/knowledge-bases")
                        .cookie(cookieA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + kbName + "\",\"description\":\"A 的库\"}"))
                .andExpect(status().isCreated());

        KnowledgeBase kb = knowledgeBaseRepository
                .findByNameAndUserId(kbName, userOf(usernameA).getId())
                .orElseThrow();

        // B 的列表里不能出现 A 的库
        mockMvc.perform(get("/api/knowledge-bases").cookie(cookieB))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString(kbName))));

        // 改 / 删 / 检索 / 问答 / 导出 / 导入 / 上传 / 文档列表 / 会话列表：全部 404
        mockMvc.perform(put("/api/knowledge-bases/{id}", kb.getId())
                        .cookie(cookieB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"B 改的库名\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("资源不存在"));
        mockMvc.perform(delete("/api/knowledge-bases/{id}", kb.getId()).cookie(cookieB))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/knowledge-bases/{id}/search", kb.getId())
                        .cookie(cookieB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\":\"测试\"}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/knowledge-bases/{id}/chat", kb.getId())
                        .cookie(cookieB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"测试\"}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/knowledge-bases/{id}/export", kb.getId()).cookie(cookieB))
                .andExpect(status().isNotFound());
        mockMvc.perform(multipart("/api/knowledge-bases/{id}/import", kb.getId())
                        .file(textFile())
                        .cookie(cookieB))
                .andExpect(status().isNotFound());
        mockMvc.perform(multipart("/api/knowledge-bases/{id}/documents", kb.getId())
                        .file(textFile())
                        .cookie(cookieB))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/knowledge-bases/{id}/documents", kb.getId()).cookie(cookieB))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/knowledge-bases/{id}/sessions", kb.getId()).cookie(cookieB))
                .andExpect(status().isNotFound());

        // 考点：列表 / 导入 / 清空 / 删单条，B 全 404（鉴权在 CSV 解析之前）
        Long pointId = examPointRepository.list(userOf(usernameA).getId(), kb.getId()).stream()
                .map(com.kaoyan.ragqa.repository.ExamPointRepository.ExamPointRow::id)
                .findFirst()
                .orElseGet(() -> {
                    examPointRepository.upsert(userOf(usernameA).getId(), kb.getId(),
                            new com.kaoyan.ragqa.repository.ExamPointRepository.Snapshot(
                                    "第1章", "线程", "KEY", "SINGLE_CHOICE"));
                    return examPointRepository.list(userOf(usernameA).getId(), kb.getId())
                            .get(0).id();
                });
        mockMvc.perform(get("/api/exam-points")
                        .param("knowledgeBaseId", String.valueOf(kb.getId()))
                        .cookie(cookieB))
                .andExpect(status().isNotFound());
        mockMvc.perform(multipart("/api/exam-points/import")
                        .file(textFile())
                        .param("knowledgeBaseId", String.valueOf(kb.getId()))
                        .cookie(cookieB))
                .andExpect(status().isNotFound());
        mockMvc.perform(delete("/api/exam-points")
                        .param("knowledgeBaseId", String.valueOf(kb.getId()))
                        .cookie(cookieB))
                .andExpect(status().isNotFound());
        mockMvc.perform(delete("/api/exam-points/{id}", pointId).cookie(cookieB))
                .andExpect(status().isNotFound());

        // 题目删除：B 不能删 A 的题（404），A 自己删返回 204
        Long questionId = quizRepository.insertQuestion(new com.kaoyan.ragqa.repository.QuizRepository.NewQuestion(
                userOf(usernameA).getId(), kb.getId(), null, null, "a.md",
                "进程是资源分配的基本单位", "进程是资源分配的基本单位", "CHOICE",
                "进程和线程的核心区别是什么？", "b".repeat(64),
                "[{\"key\":\"A\",\"text\":\"进程是资源分配的基本单位\"},"
                        + "{\"key\":\"B\",\"text\":\"线程是资源分配的基本单位\"},"
                        + "{\"key\":\"C\",\"text\":\"两者完全相同\"},"
                        + "{\"key\":\"D\",\"text\":\"以上都不对\"}]",
                "A", null, "解析", "进程管理", "第1章 操作系统", "3", null, "test-model", null, null));
        mockMvc.perform(delete("/api/quiz/questions/{id}", questionId).cookie(cookieB))
                .andExpect(status().isNotFound());
        mockMvc.perform(delete("/api/quiz/questions/{id}", questionId).cookie(cookieA))
                .andExpect(status().isNoContent());

        // 管理员也改不动普通用户的库
        mockMvc.perform(put("/api/knowledge-bases/{id}", kb.getId())
                        .cookie(adminCookie)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"管理员改的库名\"}"))
                .andExpect(status().isNotFound());

        // A 自己访问同一资源是 200，证明上面的 404 是隔离而不是接口坏了
        mockMvc.perform(get("/api/exam-points")
                        .param("knowledgeBaseId", String.valueOf(kb.getId()))
                        .cookie(cookieA))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/knowledge-bases").cookie(cookieA))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(kbName)));
    }

    @Test
    void userCannotTouchAnotherUsersDocumentOrSession() throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String usernameA = "a" + suffix;
        String usernameB = "b" + suffix;
        userAdminService.create(usernameA, "password123", "用户A");
        userAdminService.create(usernameB, "password123", "用户B");

        Cookie cookieA = login(usernameA, "password123");
        Cookie cookieB = login(usernameB, "password123");

        Long userAId = userOf(usernameA).getId();
        KnowledgeBase kb = knowledgeBaseRepository.save(
                new KnowledgeBase(userAId, "文档隔离-" + suffix, "A 的库"));
        Document document = documentRepository.save(new Document(
                kb.getId(), "a.txt", "test/not-exists-a.txt", null, DocumentStatus.CHUNKED));
        ChatSession session = chatSessionRepository.save(
                new ChatSession(userAId, kb.getId(), "A 的会话"));

        // 文档：读 / 重解析 / 删除，B 全 404；A 自己可读
        mockMvc.perform(get("/api/documents/{id}", document.getId()).cookie(cookieA))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/documents/{id}", document.getId()).cookie(cookieB))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/documents/{id}/reparse", document.getId()).cookie(cookieB))
                .andExpect(status().isNotFound());
        mockMvc.perform(delete("/api/documents/{id}", document.getId()).cookie(cookieB))
                .andExpect(status().isNotFound());

        // 会话：消息 / 删除，B 全 404；A 自己可读
        mockMvc.perform(get("/api/sessions/{id}/messages", session.getId()).cookie(cookieA))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/sessions/{id}/messages", session.getId()).cookie(cookieB))
                .andExpect(status().isNotFound());
        mockMvc.perform(delete("/api/sessions/{id}", session.getId()).cookie(cookieB))
                .andExpect(status().isNotFound());
    }

    private AppUser userOf(String username) {
        return userAdminService.listAll().stream()
                .filter(user -> username.equals(user.getUsername()))
                .findFirst()
                .orElseThrow();
    }

    private static MockMultipartFile textFile() {
        return new MockMultipartFile("file", "a.txt", "text/plain", "hello".getBytes());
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
}
