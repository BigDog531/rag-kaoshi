package com.kaoyan.ragqa.service.retrieval;

import com.jayway.jsonpath.JsonPath;
import com.kaoyan.ragqa.entity.Chunk;
import com.kaoyan.ragqa.entity.Document;
import com.kaoyan.ragqa.entity.KnowledgeBase;
import com.kaoyan.ragqa.entity.enums.DocumentStatus;
import com.kaoyan.ragqa.repository.ChunkRepository;
import com.kaoyan.ragqa.repository.ChunkVectorRepository;
import com.kaoyan.ragqa.repository.DocumentRepository;
import com.kaoyan.ragqa.repository.KnowledgeBaseRepository;
import com.kaoyan.ragqa.service.DocumentStartupRecovery;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * F5 端到端集成测试：真实上传 → 解析 → 分块 → 自动向量入库 → 检索接口。
 * 真实 Spring 上下文 + 真实 PostgreSQL + 真实异步线程 + 真实 bge 模型。
 *
 * 不能加 @Transactional：入库在异步线程、独立事务中执行，测试事务里的数据对其不可见。
 * 每个用例自建临时知识库，@AfterEach 删库、删文件。
 */
@Tag("real-model")
@SpringBootTest(properties = "app.upload.dir=target/test-uploads-f5")
@AutoConfigureMockMvc
class VectorIndexingIntegrationTest {

    private static final Duration WAIT_TIMEOUT = Duration.ofSeconds(60);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private ChunkRepository chunkRepository;

    @Autowired
    private ChunkVectorRepository chunkVectorRepository;

    @Autowired
    private KnowledgeBaseRepository knowledgeBaseRepository;

    @Autowired
    private DocumentStartupRecovery startupRecovery;

    @Value("${app.upload.dir}")
    private String uploadDir;

    private final List<Long> createdKnowledgeBaseIds = new ArrayList<>();

    @AfterEach
    void cleanUp() throws IOException {
        for (Long kbId : createdKnowledgeBaseIds) {
            knowledgeBaseRepository.deleteById(kbId);
        }
        createdKnowledgeBaseIds.clear();
        deleteRecursively(uploadRoot());
    }

    @Test
    void uploadedMarkdownIsIndexedAndSearchable() throws Exception {
        long kbId = createKnowledgeBase("index");
        long documentId = upload(kbId, "数据链路层.md",
                validMarkdown().getBytes(StandardCharsets.UTF_8));

        awaitIndexed(documentId);

        long chunkCount = chunkRepository.countByDocumentId(documentId);
        assertThat(chunkCount).isGreaterThan(0);
        assertThat(chunkVectorRepository.countEmbeddedByDocumentId(documentId))
                .isEqualTo(chunkCount);

        mockMvc.perform(post("/api/knowledge-bases/{kbId}/search", kbId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\":\"CSMA/CD 的冲突检测\",\"topK\":3}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].text").value(containsString("CSMA/CD")))
                .andExpect(jsonPath("$[0].documentId").value(documentId))
                .andExpect(jsonPath("$[0].fileName").value("数据链路层.md"));
    }

    @Test
    void searchNeverLeaksAcrossKnowledgeBases() throws Exception {
        long firstKb = createKnowledgeBase("crossA");
        long secondKb = createKnowledgeBase("crossB");
        byte[] content = validMarkdown().getBytes(StandardCharsets.UTF_8);

        long firstDocument = upload(firstKb, "共享.md", content);
        long secondDocument = upload(secondKb, "共享.md", content);
        awaitIndexed(firstDocument);
        awaitIndexed(secondDocument);

        MvcResult result = mockMvc.perform(post("/api/knowledge-bases/{kbId}/search", secondKb)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\":\"CSMA/CD 的冲突检测\",\"topK\":10}"))
                .andExpect(status().isOk())
                .andReturn();

        List<Number> returnedIds = JsonPath.read(
                result.getResponse().getContentAsString(StandardCharsets.UTF_8), "$[*].chunkId");
        Set<Long> secondKbChunkIds = chunkRepository
                .findByDocumentIdOrderByChunkIndexAsc(secondDocument).stream()
                .map(Chunk::getId)
                .collect(Collectors.toSet());

        assertThat(returnedIds).isNotEmpty();
        assertThat(returnedIds.stream().map(Number::longValue).toList())
                .allSatisfy(id -> assertThat(secondKbChunkIds).contains(id));
    }

    @Test
    void reparseIndexedDocumentRebuildsVectors() throws Exception {
        long kbId = createKnowledgeBase("reindex");
        long documentId = upload(kbId, "数据链路层.md",
                validMarkdown().getBytes(StandardCharsets.UTF_8));
        awaitIndexed(documentId);
        Long oldFirstChunkId = chunkRepository
                .findByDocumentIdOrderByChunkIndexAsc(documentId).get(0).getId();

        mockMvc.perform(post("/api/documents/{id}/reparse", documentId))
                .andExpect(status().isAccepted());

        Document regenerated = awaitReindexed(documentId, oldFirstChunkId);
        assertThat(regenerated.getErrorMessage()).isNull();
        long chunkCount = chunkRepository.countByDocumentId(documentId);
        assertThat(chunkCount).isGreaterThan(0);
        assertThat(chunkVectorRepository.countEmbeddedByDocumentId(documentId))
                .isEqualTo(chunkCount);
    }

    @Test
    void startupRecoveryReindexesChunkedDocument() throws Exception {
        long kbId = createKnowledgeBase("recover");
        long documentId = upload(kbId, "数据链路层.md",
                validMarkdown().getBytes(StandardCharsets.UTF_8));
        awaitIndexed(documentId);
        Long oldFirstChunkId = chunkRepository
                .findByDocumentIdOrderByChunkIndexAsc(documentId).get(0).getId();

        // 模拟进程在“分块已提交、入库未完成”窗口退出
        Document chunked = documentRepository.findById(documentId).orElseThrow();
        chunked.setStatus(DocumentStatus.CHUNKED);
        documentRepository.saveAndFlush(chunked);

        startupRecovery.recoverAfterRestart();

        awaitReindexed(documentId, oldFirstChunkId);
        long chunkCount = chunkRepository.countByDocumentId(documentId);
        assertThat(chunkCount).isGreaterThan(0);
        assertThat(chunkVectorRepository.countEmbeddedByDocumentId(documentId))
                .isEqualTo(chunkCount);
    }

    private long createKnowledgeBase(String suffix) {
        KnowledgeBase kb = knowledgeBaseRepository.saveAndFlush(
                new KnowledgeBase(1L, "F5-" + suffix + "-" + UUID.randomUUID(), "F5 集成测试临时知识库"));
        createdKnowledgeBaseIds.add(kb.getId());
        return kb.getId();
    }

    private long upload(long kbId, String fileName, byte[] content) throws Exception {
        MvcResult result = mockMvc.perform(multipart("/api/knowledge-bases/{kbId}/documents", kbId)
                        .file(new MockMultipartFile("file", fileName, "text/markdown", content)))
                .andExpect(status().isCreated())
                .andReturn();
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        return ((Number) JsonPath.read(body, "$.documentId")).longValue();
    }

    /** 轮询到 INDEXED；自动入库包含模型加载与推理，超时放宽到 60s。 */
    private Document awaitIndexed(long documentId) throws InterruptedException {
        long deadline = System.nanoTime() + WAIT_TIMEOUT.toNanos();
        Document last = null;
        while (System.nanoTime() < deadline) {
            last = documentRepository.findById(documentId).orElse(null);
            if (last != null && last.getStatus() == DocumentStatus.INDEXED) {
                return last;
            }
            if (last != null && last.getStatus() == DocumentStatus.FAILED) {
                throw new AssertionError("自动入库失败: " + last.getErrorMessage());
            }
            Thread.sleep(100);
        }
        throw new AssertionError("等待 INDEXED 超时，最后状态: "
                + (last == null ? "文档不存在" : last.getStatus()));
    }

    /** 重解析以“首块 ID 变化 + 回到 INDEXED”作为真正跑完一轮的信号。 */
    private Document awaitReindexed(long documentId, Long previousFirstChunkId)
            throws InterruptedException {
        long deadline = System.nanoTime() + WAIT_TIMEOUT.toNanos();
        while (System.nanoTime() < deadline) {
            Document document = documentRepository.findById(documentId).orElse(null);
            List<Chunk> chunks = chunkRepository.findByDocumentIdOrderByChunkIndexAsc(documentId);
            if (document != null
                    && document.getStatus() == DocumentStatus.INDEXED
                    && !chunks.isEmpty()
                    && !chunks.get(0).getId().equals(previousFirstChunkId)) {
                return document;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("重解析并重建向量未在超时内完成: documentId=" + documentId);
    }

    private Path uploadRoot() {
        return Paths.get(uploadDir).toAbsolutePath().normalize();
    }

    private static String validMarkdown() {
        String paragraph = "CSMA/CD 是载波监听多点接入/碰撞检测协议，用于共享式以太网的介质访问控制。";
        return """
                # 计算机网络
                ## 数据链路层
                ### CSMA/CD
                """ + paragraph.repeat(8) + "\n"
                + "### 以太网帧\n"
                + "以太网帧包含目的地址、源地址、类型与数据字段。\n\n"
                + "## 局域网\n"
                + "局域网通过交换机连接多台主机。\n";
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
