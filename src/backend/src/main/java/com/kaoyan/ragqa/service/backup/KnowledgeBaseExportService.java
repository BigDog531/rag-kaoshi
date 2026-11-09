package com.kaoyan.ragqa.service.backup;

import com.kaoyan.ragqa.entity.Document;
import com.kaoyan.ragqa.entity.KnowledgeBase;
import com.kaoyan.ragqa.repository.DocumentRepository;
import com.kaoyan.ragqa.repository.KnowledgeBaseRepository;
import com.kaoyan.ragqa.service.DocumentFileStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 整库导出：把原始文件 + manifest.json 打包成 zip 流式写出。
 * 清单写在包尾，这样每份文件只需读一遍就能同时写内容、算 SHA-256、记录大小。
 */
@Service
public class KnowledgeBaseExportService {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeBaseExportService.class);
    private static final int BUFFER_SIZE = 8192;

    private final KnowledgeBaseRepository knowledgeBaseRepository;
    private final DocumentRepository documentRepository;
    private final DocumentFileStore fileStore;
    private final BackupProcessingProfile processingProfile;
    private final ObjectMapper objectMapper;

    public KnowledgeBaseExportService(KnowledgeBaseRepository knowledgeBaseRepository,
                                      DocumentRepository documentRepository,
                                      DocumentFileStore fileStore,
                                      BackupProcessingProfile processingProfile,
                                      ObjectMapper objectMapper) {
        this.knowledgeBaseRepository = knowledgeBaseRepository;
        this.documentRepository = documentRepository;
        this.fileStore = fileStore;
        this.processingProfile = processingProfile;
        this.objectMapper = objectMapper;
    }

    /** 控制器在开始写响应前调用，保证不存在或不属于当前用户的库返回 404 而不是半截 zip。 */
    public KnowledgeBase requireKnowledgeBase(Long kbId, Long userId) {
        return knowledgeBaseRepository.findByIdAndUserId(kbId, userId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "资源不存在"));
    }

    public String suggestedFileName(KnowledgeBase kb) {
        return "kb-" + kb.getId() + "-" + sanitizeFileName(kb.getName()) + ".zip";
    }

    public void writeZip(Long kbId, Long userId, OutputStream out) throws IOException {
        KnowledgeBase kb = requireKnowledgeBase(kbId, userId);
        List<Document> documents = documentRepository.findByKnowledgeBaseIdOrderByCreatedAtDesc(kbId);
        List<BackupManifest.DocumentEntry> entries = new ArrayList<>();

        try (ZipOutputStream zos = new ZipOutputStream(out, java.nio.charset.StandardCharsets.UTF_8)) {
            for (Document document : documents) {
                Path file;
                try {
                    file = fileStore.resolve(document.getStoragePath());
                } catch (RuntimeException e) {
                    log.warn("导出跳过路径非法的文档: kbId={}, documentId={}, reason={}",
                            kbId, document.getId(), e.getMessage());
                    continue;
                }
                if (!Files.isRegularFile(file)) {
                    log.warn("导出跳过磁盘缺失的文档: kbId={}, documentId={}, path={}",
                            kbId, document.getId(), document.getStoragePath());
                    continue;
                }

                String entryName = BackupManifest.FILES_PREFIX + document.getId() + "-"
                        + sanitizeFileName(document.getFileName());
                MessageDigest digest = sha256Digest();
                long size = 0;
                zos.putNextEntry(new ZipEntry(entryName));
                try (InputStream in = Files.newInputStream(file)) {
                    byte[] buffer = new byte[BUFFER_SIZE];
                    int read;
                    while ((read = in.read(buffer)) != -1) {
                        zos.write(buffer, 0, read);
                        digest.update(buffer, 0, read);
                        size += read;
                    }
                }
                zos.closeEntry();

                entries.add(new BackupManifest.DocumentEntry(
                        entryName,
                        document.getFileName(),
                        size,
                        HexFormat.of().formatHex(digest.digest()),
                        document.getStatus().name()));
            }

            BackupManifest manifest = new BackupManifest(
                    BackupManifest.FORMAT,
                    BackupManifest.VERSION,
                    Instant.now(),
                    new BackupManifest.KnowledgeBaseInfo(kb.getName(), kb.getDescription()),
                    processingProfile.current(),
                    entries);
            zos.putNextEntry(new ZipEntry(BackupManifest.MANIFEST_ENTRY));
            zos.write(objectMapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(manifest));
            zos.closeEntry();
            zos.finish();
        }
    }

    private static MessageDigest sha256Digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("当前 JVM 不支持 SHA-256", e);
        }
    }

    /** 文件名只用于展示与 zip 条目名，去掉路径分隔符、盘符与 Windows 非法字符。 */
    static String sanitizeFileName(String raw) {
        String name = raw == null ? "" : raw.strip();
        name = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_");
        if (name.isBlank()) {
            return "file";
        }
        return name.length() > 120 ? name.substring(0, 120) : name;
    }
}
