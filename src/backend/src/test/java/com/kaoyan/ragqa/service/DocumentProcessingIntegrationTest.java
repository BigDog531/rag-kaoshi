package com.kaoyan.ragqa.service;

import com.jayway.jsonpath.JsonPath;
import com.kaoyan.ragqa.entity.Chunk;
import com.kaoyan.ragqa.entity.Document;
import com.kaoyan.ragqa.entity.KnowledgeBase;
import com.kaoyan.ragqa.entity.enums.DocumentStatus;
import com.kaoyan.ragqa.repository.ChunkRepository;
import com.kaoyan.ragqa.repository.DocumentRepository;
import com.kaoyan.ragqa.repository.KnowledgeBaseRepository;
import org.apache.poi.sl.usermodel.Placeholder;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTextBox;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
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

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.greaterThan;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * F3 解析链路集成测试：真实 Spring 上下文 + 真实 PostgreSQL + 真实异步线程，不 mock。
 *
 * 关键点：本类不能加 @Transactional。解析在独立线程、独立事务中执行，
 * 测试事务里的数据对异步线程不可见；同时类级事务会让 PARSING 状态永远不提交。
 * 因此改为每个用例自建临时知识库，@AfterEach 手动删库、删文件。
 */
@SpringBootTest(properties = {
        "app.upload.dir=target/test-uploads",
        "app.indexing.auto=false"
})
@AutoConfigureMockMvc
class DocumentProcessingIntegrationTest {

    private static final Duration WAIT_TIMEOUT = Duration.ofSeconds(10);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private ChunkRepository chunkRepository;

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
    void uploadedMarkdownIsParsedIntoChunks() throws Exception {
        long kbId = createKnowledgeBase("md");
        long documentId = upload(kbId, "数据链路层.md", "text/markdown",
                validMarkdown().getBytes(StandardCharsets.UTF_8), 201);

        Document document = awaitStatus(documentId, DocumentStatus.CHUNKED);

        assertThat(document.getErrorMessage()).isNull();
        List<Chunk> chunks = chunkRepository.findByDocumentIdOrderByChunkIndexAsc(documentId);
        assertThat(chunks).hasSizeGreaterThan(1);
        assertThat(chunks).allSatisfy(chunk -> {
            assertThat(chunk.getDocumentId()).isEqualTo(documentId);
            assertThat(chunk.getKnowledgeBaseId()).isEqualTo(kbId);
            assertThat(chunk.getRawText()).isNotBlank();
        });
        assertThat(chunks).extracting(Chunk::getChunkIndex)
                .containsExactlyElementsOf(IntStream.range(0, chunks.size()).boxed().toList());
        assertThat(chunks).anySatisfy(chunk ->
                assertThat(chunk.getRawText()).contains("CSMA/CD"));
        assertThat(chunks).anySatisfy(chunk ->
                assertThat(chunk.getRawText()).contains("数据链路层"));
    }

    @Test
    void uploadedDocxIsParsedIntoChunksWithHeadingPath() throws Exception {
        long kbId = createKnowledgeBase("docx");
        long documentId = upload(kbId, "数据结构笔记.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                docxBytes(), 201);

        awaitStatus(documentId, DocumentStatus.CHUNKED);

        List<Chunk> chunks = chunkRepository.findByDocumentIdOrderByChunkIndexAsc(documentId);
        assertThat(chunks).isNotEmpty();
        assertThat(chunks).anySatisfy(chunk ->
                assertThat(chunk.getRawText()).contains("线性表的顺序存储"));
        assertThat(chunks).anySatisfy(chunk ->
                assertThat(chunk.getRawText()).contains("第一章 数据结构"));
    }

    @Test
    void uploadedPptxIsParsedOneSlidePerSection() throws Exception {
        long kbId = createKnowledgeBase("pptx");
        long documentId = upload(kbId, "第一讲.pptx",
                "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                pptxBytes(), 201);

        awaitStatus(documentId, DocumentStatus.CHUNKED);

        List<Chunk> chunks = chunkRepository.findByDocumentIdOrderByChunkIndexAsc(documentId);
        assertThat(chunks).isNotEmpty();
        assertThat(chunks).anySatisfy(chunk -> {
            assertThat(chunk.getRawText()).contains("第 1 页：第 1 讲 计算机网络体系结构");
            assertThat(chunk.getRawText()).contains("OSI 七层模型");
        });
    }

    @Test
    void uploadedTxtIsParsedInOriginalOrder() throws Exception {
        long kbId = createKnowledgeBase("txt");
        String content = "第一段：数据链路层负责相邻节点通信。\n\n第二段：网络层负责路由选择。";
        long documentId = upload(kbId, "笔记.txt", MediaType.TEXT_PLAIN_VALUE,
                content.getBytes(StandardCharsets.UTF_8), 201);

        awaitStatus(documentId, DocumentStatus.CHUNKED);

        List<Chunk> chunks = chunkRepository.findByDocumentIdOrderByChunkIndexAsc(documentId);
        assertThat(chunks).isNotEmpty();
        String all = String.join("\n", chunks.stream().map(Chunk::getRawText).toList());
        assertThat(all.indexOf("第一段")).isLessThan(all.indexOf("第二段"));
    }

    @Test
    void blankTextFileFailsWithReadableReason() throws Exception {
        long kbId = createKnowledgeBase("blank");
        long documentId = upload(kbId, "空白.txt", MediaType.TEXT_PLAIN_VALUE,
                "   \n\n  ".getBytes(StandardCharsets.UTF_8), 201);

        Document document = awaitStatus(documentId, DocumentStatus.FAILED);

        assertThat(document.getErrorMessage()).contains("未解析到");
        assertThat(chunkRepository.findByDocumentIdOrderByChunkIndexAsc(documentId)).isEmpty();
    }

    @Test
    void corruptPdfFailsWithReadableReason() throws Exception {
        long kbId = createKnowledgeBase("pdf");
        long documentId = upload(kbId, "损坏.pdf", MediaType.APPLICATION_PDF_VALUE,
                "this is not a pdf".getBytes(StandardCharsets.UTF_8), 201);

        Document document = awaitStatus(documentId, DocumentStatus.FAILED);

        assertThat(document.getErrorMessage()).contains("PDF");
        assertThat(chunkRepository.findByDocumentIdOrderByChunkIndexAsc(documentId)).isEmpty();
    }

    @Test
    void duplicateUploadOfFailedDocumentTriggersRetry() throws Exception {
        long kbId = createKnowledgeBase("retry");
        byte[] blank = "   \n\n  ".getBytes(StandardCharsets.UTF_8);
        long documentId = upload(kbId, "空白.txt", MediaType.TEXT_PLAIN_VALUE, blank, 201);

        Document failed = awaitStatus(documentId, DocumentStatus.FAILED);
        assertThat(failed.getErrorMessage()).contains("未解析到");

        // 模拟用户修复源文件：替换磁盘内容后再次上传相同字节（去重命中旧记录并自动重试）
        Path storedFile = uploadRoot().resolve(failed.getStoragePath());
        Files.writeString(storedFile, "修复后的正文：数据链路层。", StandardCharsets.UTF_8);

        long retriedId = upload(kbId, "空白.txt", MediaType.TEXT_PLAIN_VALUE, blank, 200);

        assertThat(retriedId).isEqualTo(documentId);
        awaitStatus(documentId, DocumentStatus.CHUNKED);
        assertThat(chunkRepository.findByDocumentIdOrderByChunkIndexAsc(documentId)).isNotEmpty();
        assertThat(documentRepository.findByKnowledgeBaseId(kbId)).hasSize(1);
    }

    @Test
    void reparseRegeneratesChunksWithoutDuplicates() throws Exception {
        long kbId = createKnowledgeBase("reparse");
        long documentId = upload(kbId, "数据链路层.md", "text/markdown",
                validMarkdown().getBytes(StandardCharsets.UTF_8), 201);
        awaitStatus(documentId, DocumentStatus.CHUNKED);
        List<Chunk> before = chunkRepository.findByDocumentIdOrderByChunkIndexAsc(documentId);
        assertThat(before).isNotEmpty();
        Long oldFirstChunkId = before.get(0).getId();

        mockMvc.perform(post("/api/documents/{id}/reparse", documentId))
                .andExpect(status().isAccepted());

        Document after = awaitChunkRegenerated(documentId, oldFirstChunkId);

        assertThat(after.getStatus()).isEqualTo(DocumentStatus.CHUNKED);
        List<Chunk> chunks = chunkRepository.findByDocumentIdOrderByChunkIndexAsc(documentId);
        assertThat(chunks).extracting(Chunk::getChunkIndex)
                .containsExactlyElementsOf(IntStream.range(0, chunks.size()).boxed().toList());
    }

    @Test
    void reparseWhileParsingReturnsConflict() throws Exception {
        long kbId = createKnowledgeBase("conflict");
        long documentId = upload(kbId, "笔记.txt", MediaType.TEXT_PLAIN_VALUE,
                "数据链路层。".getBytes(StandardCharsets.UTF_8), 201);
        awaitStatus(documentId, DocumentStatus.CHUNKED);
        Document document = documentRepository.findById(documentId).orElseThrow();
        document.setStatus(DocumentStatus.PARSING);
        documentRepository.saveAndFlush(document);

        mockMvc.perform(post("/api/documents/{id}/reparse", documentId))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("文档正在解析中，请稍后再试"));
    }

    @Test
    void deleteRemovesDocumentChunksAndStoredFile() throws Exception {
        long kbId = createKnowledgeBase("delete");
        long documentId = upload(kbId, "笔记.txt", MediaType.TEXT_PLAIN_VALUE,
                "数据链路层。".getBytes(StandardCharsets.UTF_8), 201);
        Document document = awaitStatus(documentId, DocumentStatus.CHUNKED);
        Path storedFile = uploadRoot().resolve(document.getStoragePath());
        assertThat(storedFile).exists();

        mockMvc.perform(delete("/api/documents/{id}", documentId))
                .andExpect(status().isNoContent());

        assertThat(documentRepository.findById(documentId)).isEmpty();
        assertThat(chunkRepository.countByDocumentId(documentId)).isZero();
        assertThat(storedFile).doesNotExist();
    }

    @Test
    void listsDocumentsWithChunkCountsAndReturns404ForMissingResources() throws Exception {
        long kbId = createKnowledgeBase("list");
        long documentId = upload(kbId, "笔记.txt", MediaType.TEXT_PLAIN_VALUE,
                "数据链路层。".getBytes(StandardCharsets.UTF_8), 201);
        awaitStatus(documentId, DocumentStatus.CHUNKED);

        mockMvc.perform(get("/api/knowledge-bases/{kbId}/documents", kbId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].documentId").value(documentId))
                .andExpect(jsonPath("$[0].status").value("CHUNKED"))
                .andExpect(jsonPath("$[0].chunkCount", greaterThan(0)));

        mockMvc.perform(get("/api/knowledge-bases/{kbId}/documents", 999_999L))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/documents/{id}", 999_999L))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/documents/{id}/reparse", 999_999L))
                .andExpect(status().isNotFound());
    }

    @Test
    void startupRecoveryFailsInterruptedParsingAndRequeuesPending() throws Exception {
        long kbId = createKnowledgeBase("recover");

        long interruptedId = upload(kbId, "中断.md", "text/markdown",
                validMarkdown().getBytes(StandardCharsets.UTF_8), 201);
        awaitStatus(interruptedId, DocumentStatus.CHUNKED);
        // 模拟进程在解析途中退出：PARSING 已提交，但没有线程会再处理它
        Document interrupted = documentRepository.findById(interruptedId).orElseThrow();
        interrupted.setStatus(DocumentStatus.PARSING);
        documentRepository.saveAndFlush(interrupted);

        long pendingId = upload(kbId, "待解析.txt", MediaType.TEXT_PLAIN_VALUE,
                "第一段：数据链路层。\n\n第二段：网络层。".getBytes(StandardCharsets.UTF_8), 201);
        awaitStatus(pendingId, DocumentStatus.CHUNKED);
        Long oldFirstChunkId = chunkRepository
                .findByDocumentIdOrderByChunkIndexAsc(pendingId).get(0).getId();
        // 模拟重启时还在内存队列里排队：任务已随进程丢失，只剩 PENDING 记录
        Document pending = documentRepository.findById(pendingId).orElseThrow();
        pending.setStatus(DocumentStatus.PENDING);
        documentRepository.saveAndFlush(pending);

        startupRecovery.recoverAfterRestart();

        Document recovered = documentRepository.findById(interruptedId).orElseThrow();
        assertThat(recovered.getStatus()).isEqualTo(DocumentStatus.FAILED);
        assertThat(recovered.getErrorMessage())
                .contains("服务重启")
                .contains("解析中")
                .contains("重解析");

        // PENDING 被重新入队并真的重新跑完一轮解析
        awaitChunkRegenerated(pendingId, oldFirstChunkId);
        assertThat(documentRepository.findById(pendingId).orElseThrow().getStatus())
                .isEqualTo(DocumentStatus.CHUNKED);
    }

    @Test
    void sameContentInTwoKnowledgeBasesProducesSeparateChunks() throws Exception {
        long firstKb = createKnowledgeBase("crossA");
        long secondKb = createKnowledgeBase("crossB");
        byte[] content = "第一段：数据链路层。\n\n第二段：网络层。".getBytes(StandardCharsets.UTF_8);

        long firstDocument = upload(firstKb, "共享.txt", MediaType.TEXT_PLAIN_VALUE, content, 201);
        long secondDocument = upload(secondKb, "共享.txt", MediaType.TEXT_PLAIN_VALUE, content, 201);
        awaitStatus(firstDocument, DocumentStatus.CHUNKED);
        awaitStatus(secondDocument, DocumentStatus.CHUNKED);

        assertThat(chunkRepository.findByDocumentIdOrderByChunkIndexAsc(firstDocument))
                .isNotEmpty()
                .allSatisfy(chunk -> assertThat(chunk.getKnowledgeBaseId()).isEqualTo(firstKb));
        assertThat(chunkRepository.findByDocumentIdOrderByChunkIndexAsc(secondDocument))
                .isNotEmpty()
                .allSatisfy(chunk -> assertThat(chunk.getKnowledgeBaseId()).isEqualTo(secondKb));
    }

    private long createKnowledgeBase(String suffix) {
        KnowledgeBase kb = knowledgeBaseRepository.saveAndFlush(
                new KnowledgeBase(1L, "F3-" + suffix + "-" + UUID.randomUUID(), "F3 集成测试临时知识库"));
        createdKnowledgeBaseIds.add(kb.getId());
        return kb.getId();
    }

    private long upload(long kbId, String fileName, String contentType, byte[] content,
                        int expectedStatus) throws Exception {
        MvcResult result = mockMvc.perform(multipart("/api/knowledge-bases/{kbId}/documents", kbId)
                        .file(new MockMultipartFile("file", fileName, contentType, content)))
                .andExpect(status().is(expectedStatus))
                .andReturn();
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        return ((Number) JsonPath.read(body, "$.documentId")).longValue();
    }

    /** 轮询而非固定 sleep：解析耗时与机器负载相关，等待到终态立即返回。 */
    private Document awaitStatus(long documentId, DocumentStatus expected) throws InterruptedException {
        long deadline = System.nanoTime() + WAIT_TIMEOUT.toNanos();
        Document last = null;
        while (System.nanoTime() < deadline) {
            last = documentRepository.findById(documentId).orElse(null);
            if (last != null && last.getStatus() == expected) {
                return last;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("等待 " + expected + " 超时，最后状态: "
                + (last == null ? "文档不存在" : last.getStatus()));
    }

    /** 重解析以“首块 ID 变化”作为真正跑完一轮的信号，避免状态短暂不变导致误判。 */
    private Document awaitChunkRegenerated(long documentId, Long previousFirstChunkId)
            throws InterruptedException {
        long deadline = System.nanoTime() + WAIT_TIMEOUT.toNanos();
        while (System.nanoTime() < deadline) {
            Document document = documentRepository.findById(documentId).orElse(null);
            List<Chunk> chunks = chunkRepository.findByDocumentIdOrderByChunkIndexAsc(documentId);
            if (document != null && document.getStatus() == DocumentStatus.CHUNKED
                    && !chunks.isEmpty()
                    && !chunks.get(0).getId().equals(previousFirstChunkId)) {
                return document;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("重解析未在超时内完成: documentId=" + documentId);
    }

    private Path uploadRoot() {
        return Paths.get(uploadDir).toAbsolutePath().normalize();
    }

    private static byte[] docxBytes() throws IOException {
        try (XWPFDocument document = new XWPFDocument();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            XWPFParagraph first = document.createParagraph();
            first.setStyle("Heading1");
            first.createRun().setText("第一章 数据结构");

            document.createParagraph().createRun().setText("数据结构研究数据的逻辑结构与物理存储。");

            XWPFParagraph second = document.createParagraph();
            second.setStyle("Heading2");
            second.createRun().setText("第一节 线性表");
            document.createParagraph().createRun().setText("线性表的顺序存储用一段连续内存保存元素。");

            XWPFTable table = document.createTable(2, 2);
            table.getRow(0).getCell(0).setText("存储方式");
            table.getRow(0).getCell(1).setText("特点");
            table.getRow(1).getCell(0).setText("顺序存储");
            table.getRow(1).getCell(1).setText("支持随机访问");

            document.write(out);
            return out.toByteArray();
        }
    }

    private static byte[] pptxBytes() throws IOException {
        try (XMLSlideShow slideShow = new XMLSlideShow();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            XSLFSlide slide = slideShow.createSlide();
            XSLFTextBox title = slide.createTextBox();
            title.setPlaceholder(Placeholder.TITLE);
            title.setText("第 1 讲 计算机网络体系结构");

            XSLFTextBox body = slide.createTextBox();
            body.setText("OSI 七层模型从下到上依次是物理层、数据链路层、网络层、传输层、会话层、表示层、应用层。");

            slideShow.write(out);
            return out.toByteArray();
        }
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
