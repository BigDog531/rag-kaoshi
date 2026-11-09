package com.kaoyan.ragqa.web;

import com.jayway.jsonpath.JsonPath;
import com.kaoyan.ragqa.entity.Document;
import com.kaoyan.ragqa.entity.KnowledgeBase;
import com.kaoyan.ragqa.entity.enums.DocumentStatus;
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
import org.springframework.test.web.servlet.MvcResult;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * F2 写路径集成测试：真实 Spring 上下文 + 真实 PostgreSQL，不 mock。
 *
 * @Transactional 让数据库改动在用例结束后自动回滚；文件系统不参与事务，
 * 因此上传目录指到 target/test-uploads 并在 @AfterEach 手动删除。
 */
@SpringBootTest(properties = "app.upload.dir=target/test-uploads")
@AutoConfigureMockMvc
@Transactional
class DocumentControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private KnowledgeBaseRepository knowledgeBaseRepository;

    @Value("${app.upload.dir}")
    private String uploadDir;

    @AfterEach
    void cleanUploadedFiles() throws IOException {
        deleteRecursively(Paths.get(uploadDir).toAbsolutePath().normalize());
    }

    @Test
    void uploadChineseNamedTxtPersistsRecordAndFile() throws Exception {
        KnowledgeBase kb = knowledgeBaseRepository.findByNameAndUserId("四大件", 1L).orElseThrow();
        String content = "哈希表冲突处理：链地址法。";
        MockMultipartFile file = new MockMultipartFile(
                "file", "考研笔记.txt", MediaType.TEXT_PLAIN_VALUE,
                content.getBytes(StandardCharsets.UTF_8));

        MvcResult result = mockMvc.perform(multipart("/api/knowledge-bases/{kbId}/documents", kb.getId())
                        .file(file))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.documentId").isNumber())
                .andExpect(jsonPath("$.fileName").value("考研笔记.txt"))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn();

        long documentId = ((Number) JsonPath.read(
                result.getResponse().getContentAsString(StandardCharsets.UTF_8), "$.documentId")).longValue();

        // 写后回读：确认真的落到数据库
        Document saved = documentRepository.findById(documentId).orElseThrow();
        assertThat(saved.getKnowledgeBaseId()).isEqualTo(kb.getId());
        assertThat(saved.getFileName()).isEqualTo("考研笔记.txt");
        assertThat(saved.getStatus()).isEqualTo(DocumentStatus.PENDING);
        assertThat(saved.getStoragePath())
                .startsWith(kb.getId() + "/")
                .endsWith(".txt");
        assertThat(saved.getContentHash()).hasSize(64).matches("[0-9a-f]{64}");

        // 磁盘上确实有文件，且内容与上传一致
        Path storedFile = Paths.get(uploadDir).toAbsolutePath().normalize().resolve(saved.getStoragePath());
        assertThat(storedFile).exists();
        assertThat(Files.readString(storedFile, StandardCharsets.UTF_8)).isEqualTo(content);
    }

    @Test
    void uploadMarkdownPersistsPendingRecord() throws Exception {
        // 用临时库：断言只针对本用例造的数据，避免被库里已有的真实文档撑大计数（同文件其他用例的做法）
        KnowledgeBase kb = createTempKnowledgeBase("markdown");
        MockMultipartFile file = new MockMultipartFile(
                "file", "复习计划.md", "text/markdown",
                "# 第三天：货币银行学\n".getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(multipart("/api/knowledge-bases/{kbId}/documents", kb.getId()).file(file))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.fileName").value("复习计划.md"));

        assertThat(documentRepository.findByKnowledgeBaseId(kb.getId()))
                .hasSize(1)
                .allSatisfy(doc -> {
                    assertThat(doc.getStatus()).isEqualTo(DocumentStatus.PENDING);
                    assertThat(doc.getStoragePath()).endsWith(".md");
                });
    }

    @Test
    void rejectsUnsupportedExtension() throws Exception {
        KnowledgeBase kb = knowledgeBaseRepository.findByNameAndUserId("四大件", 1L).orElseThrow();
        long before = documentRepository.count();
        MockMultipartFile file = new MockMultipartFile(
                "file", "evil.exe", MediaType.APPLICATION_OCTET_STREAM_VALUE, new byte[]{1, 2, 3});

        mockMvc.perform(multipart("/api/knowledge-bases/{kbId}/documents", kb.getId()).file(file))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("仅支持 pdf / docx / pptx / md / txt 格式"));

        assertThat(documentRepository.count()).isEqualTo(before);
        assertThat(Files.exists(Paths.get(uploadDir).toAbsolutePath().normalize())).isFalse();
    }

    @Test
    void rejectsUnknownKnowledgeBase() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file", "notes.txt", MediaType.TEXT_PLAIN_VALUE, "x".getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(multipart("/api/knowledge-bases/{kbId}/documents", 999_999L).file(file))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("资源不存在"));
    }

    @Test
    void rejectsEmptyFile() throws Exception {
        KnowledgeBase kb = knowledgeBaseRepository.findByNameAndUserId("四大件", 1L).orElseThrow();
        MockMultipartFile file = new MockMultipartFile(
                "file", "empty.txt", MediaType.TEXT_PLAIN_VALUE, new byte[0]);

        mockMvc.perform(multipart("/api/knowledge-bases/{kbId}/documents", kb.getId()).file(file))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("文件为空，无法上传"));
    }

    @Test
    void rejectsFileOverTwentyMegabytes() throws Exception {
        KnowledgeBase kb = knowledgeBaseRepository.findByNameAndUserId("四大件", 1L).orElseThrow();
        byte[] tooBig = new byte[20 * 1024 * 1024 + 1];
        MockMultipartFile file = new MockMultipartFile(
                "file", "big.txt", MediaType.TEXT_PLAIN_VALUE, tooBig);

        mockMvc.perform(multipart("/api/knowledge-bases/{kbId}/documents", kb.getId()).file(file))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("文件超过 20MB 上限"));

        // 校验在落盘前完成，磁盘上不应出现任何残留
        assertThat(Files.exists(Paths.get(uploadDir).toAbsolutePath().normalize())).isFalse();
    }

    @Test
    void duplicateContentReusesExistingDocumentWithoutSecondFile() throws Exception {
        KnowledgeBase kb = createTempKnowledgeBase("去重");
        byte[] content = "重复内容：快速排序平均时间复杂度 O(n log n)。".getBytes(StandardCharsets.UTF_8);

        MvcResult first = mockMvc.perform(multipart("/api/knowledge-bases/{kbId}/documents", kb.getId())
                        .file(new MockMultipartFile("file", "原始.txt", MediaType.TEXT_PLAIN_VALUE, content)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.duplicate").value(false))
                .andReturn();
        long firstId = ((Number) JsonPath.read(
                first.getResponse().getContentAsString(StandardCharsets.UTF_8), "$.documentId")).longValue();

        // 同内容、不同文件名：应命中已有文档，返回 200 且不新增记录、不新增文件
        MvcResult second = mockMvc.perform(multipart("/api/knowledge-bases/{kbId}/documents", kb.getId())
                        .file(new MockMultipartFile("file", "重命名副本.txt", MediaType.TEXT_PLAIN_VALUE, content)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.duplicate").value(true))
                .andExpect(jsonPath("$.fileName").value("原始.txt"))
                .andReturn();
        long secondId = ((Number) JsonPath.read(
                second.getResponse().getContentAsString(StandardCharsets.UTF_8), "$.documentId")).longValue();

        assertThat(secondId).isEqualTo(firstId);
        assertThat(documentRepository.findByKnowledgeBaseId(kb.getId())).hasSize(1);

        Path kbDir = Paths.get(uploadDir).toAbsolutePath().normalize().resolve(String.valueOf(kb.getId()));
        long storedFiles;
        try (Stream<Path> files = Files.walk(kbDir)) {
            storedFiles = files.filter(Files::isRegularFile).count();
        }
        assertThat(storedFiles).isEqualTo(1);
    }

    @Test
    void sameContentInDifferentKnowledgeBasesGetsItsOwnRecord() throws Exception {
        KnowledgeBase cs = createTempKnowledgeBase("跨库A");
        KnowledgeBase finance = createTempKnowledgeBase("跨库B");
        byte[] content = "哈希表：链地址法。".getBytes(StandardCharsets.UTF_8);

        mockMvc.perform(multipart("/api/knowledge-bases/{kbId}/documents", cs.getId())
                        .file(new MockMultipartFile("file", "笔记.txt", MediaType.TEXT_PLAIN_VALUE, content)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.duplicate").value(false));

        // 唯一约束只在同一知识库内生效，跨库同内容各自保有记录
        mockMvc.perform(multipart("/api/knowledge-bases/{kbId}/documents", finance.getId())
                        .file(new MockMultipartFile("file", "笔记.txt", MediaType.TEXT_PLAIN_VALUE, content)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.duplicate").value(false));

        assertThat(documentRepository.findByKnowledgeBaseId(cs.getId())).hasSize(1);
        assertThat(documentRepository.findByKnowledgeBaseId(finance.getId())).hasSize(1);
    }

    @Test
    void differentContentCreatesSeparateDocuments() throws Exception {
        KnowledgeBase kb = createTempKnowledgeBase("不同内容");

        mockMvc.perform(multipart("/api/knowledge-bases/{kbId}/documents", kb.getId())
                        .file(new MockMultipartFile("file", "第一篇.txt", MediaType.TEXT_PLAIN_VALUE,
                                "第一篇：操作系统进程调度。".getBytes(StandardCharsets.UTF_8))))
                .andExpect(status().isCreated());

        mockMvc.perform(multipart("/api/knowledge-bases/{kbId}/documents", kb.getId())
                        .file(new MockMultipartFile("file", "第二篇.txt", MediaType.TEXT_PLAIN_VALUE,
                                "第二篇：计网 TCP 三次握手。".getBytes(StandardCharsets.UTF_8))))
                .andExpect(status().isCreated());

        assertThat(documentRepository.findByKnowledgeBaseId(kb.getId())).hasSize(2);
    }

    /** 每个用例一个临时库：断言只针对自己造的数据，不受真实库已有文档影响（事务回滚）。 */
    private KnowledgeBase createTempKnowledgeBase(String suffix) {
        return knowledgeBaseRepository.saveAndFlush(
                new KnowledgeBase(1L, "测试库-" + suffix + "-" + UUID.randomUUID(), "集成测试临时知识库"));
    }

    private static void deleteRecursively(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }
}
