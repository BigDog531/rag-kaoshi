package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.entity.KnowledgeBase;
import com.kaoyan.ragqa.repository.DocumentRepository;
import com.kaoyan.ragqa.repository.KnowledgeBaseRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Comparator;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 写操作口令保护：配置了 UPLOAD_TOKEN 时，上传/建库/重解析/删除都必须带 X-Upload-Token。
 * 用独立 Spring 上下文属性开启口令，默认空口令放行的行为由其他既有用例覆盖。
 */
@SpringBootTest(properties = {
        "app.upload.token=test-secret",
        "app.upload.dir=target/test-uploads"
})
@AutoConfigureMockMvc
@Transactional
class UploadTokenProtectionTest {

    private static final String HEADER = UploadTokenGuard.HEADER;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private KnowledgeBaseRepository knowledgeBaseRepository;

    @Autowired
    private DocumentRepository documentRepository;

    @Value("${app.upload.dir}")
    private String uploadDir;

    @AfterEach
    void cleanUploadedFiles() throws IOException {
        Path root = Paths.get(uploadDir).toAbsolutePath().normalize();
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(root)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.delete(path);
                }
                catch (IOException ignored) {
                    // 测试清理失败不影响断言
                }
            });
        }
    }

    @Test
    void uploadWithoutTokenIsRejectedAndNothingPersisted() throws Exception {
        KnowledgeBase kb = createTempKnowledgeBase();
        long before = documentRepository.count();
        MockMultipartFile file = new MockMultipartFile(
                "file", "有料笔记.txt", MediaType.TEXT_PLAIN_VALUE,
                "正文".getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(multipart("/api/knowledge-bases/{kbId}/documents", kb.getId()).file(file))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("上传口令缺失或错误"));

        assertThat(documentRepository.count()).isEqualTo(before);
        assertThat(Files.exists(Paths.get(uploadDir).toAbsolutePath().normalize())).isFalse();
    }

    @Test
    void uploadWithWrongTokenIsRejected() throws Exception {
        KnowledgeBase kb = createTempKnowledgeBase();
        MockMultipartFile file = new MockMultipartFile(
                "file", "笔记.txt", MediaType.TEXT_PLAIN_VALUE,
                "正文".getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(multipart("/api/knowledge-bases/{kbId}/documents", kb.getId())
                        .file(file).header(HEADER, "wrong-secret"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("上传口令缺失或错误"));
    }

    @Test
    void uploadWithCorrectTokenSucceeds() throws Exception {
        KnowledgeBase kb = createTempKnowledgeBase();
        MockMultipartFile file = new MockMultipartFile(
                "file", "口令笔记.txt", MediaType.TEXT_PLAIN_VALUE,
                "正文".getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(multipart("/api/knowledge-bases/{kbId}/documents", kb.getId())
                        .file(file).header(HEADER, "test-secret"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.fileName").value("口令笔记.txt"));
    }

    @Test
    void createKnowledgeBaseWithoutTokenIsRejected() throws Exception {
        long before = knowledgeBaseRepository.count();

        mockMvc.perform(post("/api/knowledge-bases")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"F8-guard-" + UUID.randomUUID() + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("上传口令缺失或错误"));

        assertThat(knowledgeBaseRepository.count()).isEqualTo(before);
    }

    @Test
    void deleteDocumentWithoutTokenIsRejected() throws Exception {
        // 999999 不存在也先被口令拦住（401 优先于 404），保证写入口径统一
        mockMvc.perform(delete("/api/documents/{id}", 999_999L))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("上传口令缺失或错误"));
    }

    @Test
    void updateKnowledgeBaseWithoutTokenIsRejected() throws Exception {
        mockMvc.perform(put("/api/knowledge-bases/{kbId}", 999_999L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"改名\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("上传口令缺失或错误"));
    }

    @Test
    void deleteKnowledgeBaseWithoutTokenIsRejected() throws Exception {
        long kbId = createTempKnowledgeBase().getId();

        mockMvc.perform(delete("/api/knowledge-bases/{kbId}", kbId))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("上传口令缺失或错误"));

        assertThat(knowledgeBaseRepository.findById(kbId)).isPresent();
    }

    @Test
    void deleteChatSessionWithoutTokenIsRejected() throws Exception {
        mockMvc.perform(delete("/api/sessions/{sessionId}", 999_999L))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("上传口令缺失或错误"));
    }

    private KnowledgeBase createTempKnowledgeBase() {
        return knowledgeBaseRepository.saveAndFlush(
                new KnowledgeBase("F8-guard-" + UUID.randomUUID(), "口令测试"));
    }
}
