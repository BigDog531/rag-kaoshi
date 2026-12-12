package com.kaoyan.ragqa.service.retrieval;

import com.jayway.jsonpath.JsonPath;
import com.kaoyan.ragqa.entity.Document;
import com.kaoyan.ragqa.entity.KnowledgeBase;
import com.kaoyan.ragqa.entity.enums.DocumentStatus;
import com.kaoyan.ragqa.repository.DocumentRepository;
import com.kaoyan.ragqa.repository.KnowledgeBaseRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.Comparator;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * D46 写路径验收：真实上传 → 真实解析/分块/向量入库 → 自动审计 → 报告落盘。
 *
 * 不 mock 审计链路；用临时金标把上传文件标成正确段落，确保断言能区分
 * 「自动触发没跑」和「跑了但召回不达标」。CI 排除 real-model，本地需模型与数据库就绪。
 */
@Tag("real-model")
@SpringBootTest(properties = {
        "app.upload.dir=target/test-uploads-auto-audit",
        "app.audit.data-dir=target/test-audit",
        "app.audit.gold-file=gold-auto-test.json"
})
@AutoConfigureMockMvc
class RetrievalAuditAutoTriggerIntegrationTest {

    private static final Duration WAIT_TIMEOUT = Duration.ofSeconds(60);
    private static final Path AUDIT_DIR = Paths.get("target/test-audit").toAbsolutePath().normalize();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private KnowledgeBaseRepository knowledgeBaseRepository;

    @Value("${app.upload.dir}")
    private String uploadDir;

    private Long createdKnowledgeBaseId;

    @AfterEach
    void cleanUp() throws IOException {
        if (createdKnowledgeBaseId != null) {
            knowledgeBaseRepository.deleteById(createdKnowledgeBaseId);
            createdKnowledgeBaseId = null;
        }
        deleteRecursively(Paths.get(uploadDir).toAbsolutePath().normalize());
        deleteRecursively(AUDIT_DIR);
    }

    @Test
    void uploadTriggersAuditAndWritesPassReport() throws Exception {
        Files.createDirectories(AUDIT_DIR);
        Files.deleteIfExists(AUDIT_DIR.resolve("report.md"));

        String suffix = UUID.randomUUID().toString();
        String kbName = "自动审计测试-" + suffix;
        String fileName = "auto-audit-" + suffix + ".md";
        writeGoldSet(kbName, fileName);

        KnowledgeBase kb = knowledgeBaseRepository.saveAndFlush(
                new KnowledgeBase(1L, kbName, "D46 自动审计临时知识库"));
        createdKnowledgeBaseId = kb.getId();

        long documentId = upload(kb.getId(), fileName, markdown());
        awaitStatus(documentId, DocumentStatus.INDEXED);

        String report = awaitReport();
        assertThat(report)
                .contains(kbName)
                .contains("审计状态：PASS")
                .contains("recall@8")
                .contains("每章通过数 N");
    }

    private long upload(long kbId, String fileName, String content) throws Exception {
        MvcResult result = mockMvc.perform(multipart("/api/knowledge-bases/{kbId}/documents", kbId)
                        .file(new MockMultipartFile("file", fileName, "text/markdown",
                                content.getBytes(StandardCharsets.UTF_8))))
                .andExpect(status().isCreated())
                .andReturn();
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        return ((Number) JsonPath.read(body, "$.documentId")).longValue();
    }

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

    /** 报告由审计线程异步写；轮询文件内容，避免用固定 sleep 猜机器速度。 */
    private String awaitReport() throws InterruptedException, IOException {
        Path report = AUDIT_DIR.resolve("report.md");
        long deadline = System.nanoTime() + WAIT_TIMEOUT.toNanos();
        while (System.nanoTime() < deadline) {
            if (Files.isRegularFile(report)) {
                String content = Files.readString(report, StandardCharsets.UTF_8);
                if (content.contains("审计状态：")) {
                    return content;
                }
            }
            Thread.sleep(100);
        }
        throw new AssertionError("等待自动审计报告超时: " + report);
    }

    private void writeGoldSet(String kbName, String fileName) throws IOException {
        StringBuilder questions = new StringBuilder();
        for (int i = 1; i <= 20; i++) {
            if (i > 1) {
                questions.append(',');
            }
            String anchor = i % 2 == 0 ? "1.2 锚点乙" : "1.1 锚点甲";
            questions.append("""
                    {"id":"A%02d","chapter":"测试章","section":"%s","expectedFile":"%s",
                     "anchor":"%s","question":"%s讲了什么？","source":"自动审计测试",
                     "expectMissing":false,"note":"临时金标"}
                    """.formatted(i, anchor, fileName, anchor, anchor));
        }
        String gold = """
                {"knowledgeBaseName":"%s","topK":8,"questions":[%s]}
                """.formatted(kbName, questions);
        Files.writeString(AUDIT_DIR.resolve("gold-auto-test.json"), gold, StandardCharsets.UTF_8);
    }

    private static String markdown() {
        return """
                # 自动审计测试文档

                ## 1. 测试章

                ### 1.1 锚点甲

                锚点甲讲解的是自动审计触发流程：文档入库完成后，后台线程读取金标、批量向量化题干，
                再对知识库做纯余弦 top-8 检索，最后把命中率与考纲覆盖写入报告。

                ### 1.2 锚点乙

                锚点乙补充说明：审计只读业务表，不修改文档状态；召回低于护栏时写 WARN 日志，
                但不会把已经入库成功的文档改成失败。

                ## 2. 收尾

                本段用于保证分块结果非空，并让检索有可区分的正文内容。
                """;
    }

    private static void deleteRecursively(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(root)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                }
                catch (IOException ignored) {
                    // 清理测试临时文件失败不影响断言
                }
            });
        }
    }
}
