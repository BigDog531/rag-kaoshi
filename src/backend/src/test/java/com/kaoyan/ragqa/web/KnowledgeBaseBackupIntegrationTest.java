package com.kaoyan.ragqa.web;

import com.kaoyan.ragqa.entity.Document;
import com.kaoyan.ragqa.entity.KnowledgeBase;
import com.kaoyan.ragqa.entity.enums.DocumentStatus;
import com.kaoyan.ragqa.repository.DocumentRepository;
import com.kaoyan.ragqa.repository.KnowledgeBaseRepository;
import com.kaoyan.ragqa.service.DocumentStorageService;
import com.kaoyan.ragqa.service.KnowledgeBaseService;
import com.kaoyan.ragqa.service.backup.BackupManifest;
import com.kaoyan.ragqa.service.backup.BackupProcessingProfile;
import com.kaoyan.ragqa.web.dto.KnowledgeBaseImportResponse;
import org.apache.poi.sl.usermodel.Placeholder;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFTextBox;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * F10 备份链路集成测试：真实 Spring 上下文 + 真实 PostgreSQL + 真实异步解析。
 * 不能加 @Transactional：解析在独立线程、独立事务中执行，测试事务里的数据对它不可见。
 * 每个用例自建临时知识库，@AfterEach 等解析结束后删库、删文件。
 */
@SpringBootTest(properties = {
        "app.upload.dir=target/test-backup-uploads",
        "app.indexing.auto=false",
        "app.backup.max-package-mb=1",
        "app.backup.max-file-mb=20",
        "app.backup.max-files=500"
})
@AutoConfigureMockMvc
class KnowledgeBaseBackupIntegrationTest {

    private static final Duration WAIT_TIMEOUT = Duration.ofSeconds(10);
    private static final String MARKDOWN = """
            # 数据链路层
            CSMA/CD 是载波监听多点接入/碰撞检测协议，用于共享式以太网的介质访问控制。

            ## 网络层
            网络层负责路由选择与分组转发。
            """;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private KnowledgeBaseRepository knowledgeBaseRepository;

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private DocumentStorageService documentStorageService;

    @Autowired
    private KnowledgeBaseService knowledgeBaseService;

    @Autowired
    private BackupProcessingProfile processingProfile;

    @Autowired
    private ObjectMapper objectMapper;

    @Value("${app.upload.dir}")
    private String uploadDir;

    private final List<Long> createdKnowledgeBaseIds = new ArrayList<>();

    @AfterEach
    void cleanUp() throws IOException {
        for (Long kbId : createdKnowledgeBaseIds) {
            awaitSettledQuietly(kbId);
            knowledgeBaseRepository.deleteById(kbId);
        }
        createdKnowledgeBaseIds.clear();
        deleteRecursively(uploadRoot());
    }

    @Test
    void exportContainsManifestAndFilesWithCorrectSha256() throws Exception {
        long kbId = createKnowledgeBase("export");
        store(kbId, "数据链路层.md", MARKDOWN);
        store(kbId, "笔记.txt", "第一段：数据链路层。\n\n第二段：网络层。");

        byte[] zip = exportZip(kbId);
        Map<String, byte[]> entries = unzip(zip);

        assertThat(entries).containsKey(BackupManifest.MANIFEST_ENTRY);
        BackupManifest manifest = objectMapper.readValue(
                entries.get(BackupManifest.MANIFEST_ENTRY), BackupManifest.class);
        assertThat(manifest.format()).isEqualTo(BackupManifest.FORMAT);
        assertThat(manifest.version()).isEqualTo(BackupManifest.VERSION);
        assertThat(manifest.knowledgeBase().name()).startsWith("F10-export-");
        assertThat(manifest.processing()).isEqualTo(processingProfile.current());
        assertThat(manifest.documents()).hasSize(2);

        for (BackupManifest.DocumentEntry document : manifest.documents()) {
            assertThat(document.entry()).startsWith(BackupManifest.FILES_PREFIX);
            byte[] content = entries.get(document.entry());
            assertThat(content).isNotNull();
            assertThat(document.size()).isEqualTo(content.length);
            assertThat(document.sha256()).isEqualTo(sha256Hex(content));
        }
    }

    @Test
    void importRestoresDocumentsAfterKnowledgeBaseDeleted() throws Exception {
        long sourceKb = createKnowledgeBase("source");
        store(sourceKb, "数据链路层.md", MARKDOWN);
        store(sourceKb, "笔记.txt", "第一段：数据链路层。\n\n第二段：网络层。");
        awaitAllSettled(sourceKb);
        List<String> originalHashes = documentRepository.findByKnowledgeBaseId(sourceKb).stream()
                .map(Document::getContentHash)
                .sorted()
                .toList();
        assertThat(originalHashes).hasSize(2);

        byte[] zip = exportZip(sourceKb);
        knowledgeBaseService.delete(1L, sourceKb);
        createdKnowledgeBaseIds.remove(sourceKb);
        assertThat(knowledgeBaseRepository.findById(sourceKb)).isEmpty();
        assertThat(uploadRoot().resolve(String.valueOf(sourceKb))).doesNotExist();

        long targetKb = createKnowledgeBase("restore");
        KnowledgeBaseImportResponse result = importZip(targetKb, zip);

        assertThat(result.imported()).isEqualTo(2);
        assertThat(result.skipped()).isZero();
        assertThat(result.failed()).isZero();
        assertThat(result.failures()).isEmpty();

        List<Document> restored = documentRepository.findByKnowledgeBaseId(targetKb);
        assertThat(restored).hasSize(2);
        assertThat(restored.stream().map(Document::getContentHash).sorted().toList())
                .isEqualTo(originalHashes);
        for (Document document : restored) {
            assertThat(uploadRoot().resolve(document.getStoragePath())).exists();
        }
        awaitAllSettled(targetKb);
        assertThat(documentRepository.findByKnowledgeBaseId(targetKb))
                .allSatisfy(document -> assertThat(document.getStatus())
                        .isEqualTo(DocumentStatus.CHUNKED));
    }

    @Test
    void importRestoresPptxAfterExport() throws Exception {
        long sourceKb = createKnowledgeBase("pptx-source");
        documentStorageService.store(sourceKb, 1L, new MockMultipartFile(
                "file", "第一讲.pptx",
                "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                pptxBytes()));
        awaitAllSettled(sourceKb);
        String originalHash = documentRepository.findByKnowledgeBaseId(sourceKb)
                .get(0).getContentHash();

        byte[] zip = exportZip(sourceKb);
        long targetKb = createKnowledgeBase("pptx-target");
        KnowledgeBaseImportResponse result = importZip(targetKb, zip);

        assertThat(result.imported()).isEqualTo(1);
        assertThat(result.skipped()).isZero();
        assertThat(result.failed()).isZero();
        assertThat(documentRepository.findByKnowledgeBaseId(targetKb))
                .singleElement()
                .satisfies(document -> {
                    assertThat(document.getFileName()).isEqualTo("第一讲.pptx");
                    assertThat(document.getContentHash()).isEqualTo(originalHash);
                });
        awaitAllSettled(targetKb);
        assertThat(documentRepository.findByKnowledgeBaseId(targetKb))
                .allSatisfy(document -> assertThat(document.getStatus())
                        .isEqualTo(DocumentStatus.CHUNKED));
    }

    @Test
    void importSkipsDuplicatesByContentHash() throws Exception {
        long kbId = createKnowledgeBase("duplicate");
        store(kbId, "数据链路层.md", MARKDOWN);
        store(kbId, "笔记.txt", "第一段：数据链路层。\n\n第二段：网络层。");
        awaitAllSettled(kbId);
        byte[] zip = exportZip(kbId);

        long targetKb = createKnowledgeBase("duplicate-target");
        KnowledgeBaseImportResponse first = importZip(targetKb, zip);
        KnowledgeBaseImportResponse second = importZip(targetKb, zip);

        assertThat(first.imported()).isEqualTo(2);
        assertThat(first.skipped()).isZero();
        assertThat(second.imported()).isZero();
        assertThat(second.skipped()).isEqualTo(2);
        assertThat(second.failed()).isZero();
        assertThat(documentRepository.findByKnowledgeBaseId(targetKb)).hasSize(2);
    }

    @Test
    void importRejectsZipSlipEntry() throws Exception {
        long kbId = createKnowledgeBase("zip-slip");
        String evilName = "evil-" + UUID.randomUUID() + ".txt";
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(BackupManifest.MANIFEST_ENTRY, emptyManifestBytes());
        entries.put("files/ok.txt", "正常内容".getBytes(StandardCharsets.UTF_8));
        entries.put("../" + evilName, "越界内容".getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(importRequest(kbId, buildZip(entries)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("非法路径")));

        assertThat(uploadRoot().getParent().resolve(evilName)).doesNotExist();
        assertThat(Paths.get(evilName)).doesNotExist();
        assertThat(documentRepository.findByKnowledgeBaseId(kbId)).isEmpty();
    }

    @Test
    void importRejectsMissingManifest() throws Exception {
        long kbId = createKnowledgeBase("no-manifest");
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("files/a.txt", "没有清单".getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(importRequest(kbId, buildZip(entries)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("缺少 manifest.json")));
    }

    @Test
    void importRejectsOversizedPackage() throws Exception {
        long kbId = createKnowledgeBase("oversized");
        byte[] random = new byte[2 * 1024 * 1024];
        new Random(42).nextBytes(random);
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(BackupManifest.MANIFEST_ENTRY, emptyManifestBytes());
        entries.put("files/random.bin", random);

        mockMvc.perform(importRequest(kbId, buildZip(entries)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("上限")));
    }

    @Test
    void importRejectsUnknownKnowledgeBase() throws Exception {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(BackupManifest.MANIFEST_ENTRY, emptyManifestBytes());
        mockMvc.perform(importRequest(999_999L, buildZip(entries)))
                .andExpect(status().isNotFound());
    }

    @Test
    void exportRejectsUnknownKnowledgeBase() throws Exception {
        mockMvc.perform(get("/api/knowledge-bases/{kbId}/export", 999_999L))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("资源不存在"));
    }

    @Test
    void importRejectsMismatchedChunkingParameters() throws Exception {
        long kbId = createKnowledgeBase("chunk-mismatch");
        BackupManifest.ProcessingInfo mismatched = new BackupManifest.ProcessingInfo(
                new BackupManifest.Chunking(999, 60, 80),
                processingProfile.current().embedding());
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(BackupManifest.MANIFEST_ENTRY, manifestBytes(mismatched));

        mockMvc.perform(importRequest(kbId, buildZip(entries)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("分块参数")));
        assertThat(documentRepository.findByKnowledgeBaseId(kbId)).isEmpty();
    }

    @Test
    void importAcceptsLegacyManifestWithoutProcessingInfo() throws Exception {
        long kbId = createKnowledgeBase("legacy");
        byte[] content = "旧版本备份包内容".getBytes(StandardCharsets.UTF_8);
        String entry = "files/legacy.txt";
        BackupManifest legacy = new BackupManifest(
                BackupManifest.FORMAT,
                BackupManifest.VERSION,
                Instant.now(),
                new BackupManifest.KnowledgeBaseInfo("F10 旧包", null),
                null,
                List.of(new BackupManifest.DocumentEntry(
                        entry, "legacy.txt", content.length, sha256Hex(content), "CHUNKED")));
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(BackupManifest.MANIFEST_ENTRY, objectMapper.writeValueAsBytes(legacy));
        entries.put(entry, content);

        KnowledgeBaseImportResponse result = importZip(kbId, buildZip(entries));

        assertThat(result.imported()).isEqualTo(1);
        assertThat(result.failed()).isZero();
        assertThat(documentRepository.findByKnowledgeBaseId(kbId)).hasSize(1);
    }

    private long createKnowledgeBase(String suffix) {
        KnowledgeBase kb = knowledgeBaseRepository.saveAndFlush(new KnowledgeBase(
                1L, "F10-" + suffix + "-" + UUID.randomUUID(), "F10 备份集成测试临时知识库"));
        createdKnowledgeBaseIds.add(kb.getId());
        return kb.getId();
    }

    private void store(long kbId, String fileName, String content) {
        documentStorageService.store(kbId, 1L, new MockMultipartFile(
                "file", fileName, "text/markdown", content.getBytes(StandardCharsets.UTF_8)));
    }

    private byte[] exportZip(long kbId) throws Exception {
        MvcResult started = mockMvc.perform(get("/api/knowledge-bases/{kbId}/export", kbId))
                .andExpect(request().asyncStarted())
                .andReturn();
        MvcResult finished = mockMvc.perform(asyncDispatch(started))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, containsString("application/zip")))
                .andReturn();
        return finished.getResponse().getContentAsByteArray();
    }

    private KnowledgeBaseImportResponse importZip(long kbId, byte[] zip) throws Exception {
        MvcResult result = mockMvc.perform(importRequest(kbId, zip))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readValue(
                result.getResponse().getContentAsByteArray(), KnowledgeBaseImportResponse.class);
    }

    private MockMultipartHttpServletRequestBuilder importRequest(long kbId, byte[] zip) {
        return multipart("/api/knowledge-bases/{kbId}/import", kbId)
                .file(new MockMultipartFile("file", "backup.zip", "application/zip", zip));
    }

    private byte[] emptyManifestBytes() {
        return manifestBytes(null);
    }

    private byte[] manifestBytes(BackupManifest.ProcessingInfo processing) {
        BackupManifest manifest = new BackupManifest(
                BackupManifest.FORMAT,
                BackupManifest.VERSION,
                Instant.now(),
                new BackupManifest.KnowledgeBaseInfo("F10 测试库", null),
                processing,
                List.of());
        return objectMapper.writeValueAsBytes(manifest);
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

    private static byte[] buildZip(Map<String, byte[]> entries) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                zos.putNextEntry(new ZipEntry(entry.getKey()));
                zos.write(entry.getValue());
                zos.closeEntry();
            }
        }
        return out.toByteArray();
    }

    private static Map<String, byte[]> unzip(byte[] zip) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(
                new ByteArrayInputStream(zip), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                entries.put(entry.getName(), in.readAllBytes());
            }
        }
        return entries;
    }

    private static String sha256Hex(byte[] content) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(content));
        }
        catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("当前 JVM 不支持 SHA-256", e);
        }
    }

    private void awaitAllSettled(long kbId) throws InterruptedException {
        long deadline = System.nanoTime() + WAIT_TIMEOUT.toNanos();
        while (System.nanoTime() < deadline) {
            long active = documentRepository.countByKnowledgeBaseIdAndStatusIn(
                    kbId, List.of(DocumentStatus.PENDING, DocumentStatus.PARSING));
            if (active == 0) {
                return;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("等待文档解析结束超时: kbId=" + kbId);
    }

    private void awaitSettledQuietly(long kbId) {
        long deadline = System.nanoTime() + WAIT_TIMEOUT.toNanos();
        while (System.nanoTime() < deadline) {
            long active = documentRepository.countByKnowledgeBaseIdAndStatusIn(
                    kbId, List.of(DocumentStatus.PENDING, DocumentStatus.PARSING));
            if (active == 0) {
                return;
            }
            try {
                Thread.sleep(100);
            }
            catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private Path uploadRoot() {
        return Paths.get(uploadDir).toAbsolutePath().normalize();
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
