package com.kaoyan.ragqa.service;

import com.kaoyan.ragqa.entity.Document;
import com.kaoyan.ragqa.entity.enums.DocumentStatus;
import com.kaoyan.ragqa.repository.DocumentRepository;
import com.kaoyan.ragqa.repository.KnowledgeBaseRepository;
import com.kaoyan.ragqa.service.event.DocumentUploadedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * 文档入库服务：校验 → 内容哈希去重 → 落盘 → 写 document 表（状态 PENDING）。
 *
 * 文件用 UUID 重命名后存到 {上传根目录}/{kbId}/ 下，数据库只存相对路径，
 * 原始文件名仅作文档展示（不参与路径拼接，杜绝路径穿越）。
 * 同一知识库内内容 SHA-256 相同即视为重复文档，直接复用已有记录，不重复落盘。
 */
@Service
public class DocumentStorageService {

    private static final Logger log = LoggerFactory.getLogger(DocumentStorageService.class);

    /** 服务层单文件上限：超过即友好拒绝（容器层放宽到 201MB 以容纳整库备份包，这里仍是文档的最终闸门）。 */
    private static final long MAX_FILE_SIZE = 20L * 1024 * 1024;
    private static final int MAX_FILE_NAME_LENGTH = 255;
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of("pdf", "docx", "pptx", "md", "txt");

    private final DocumentRepository documentRepository;
    private final KnowledgeBaseRepository knowledgeBaseRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final Path uploadRoot;

    public DocumentStorageService(DocumentRepository documentRepository,
                                  KnowledgeBaseRepository knowledgeBaseRepository,
                                  ApplicationEventPublisher eventPublisher,
                                  @Value("${app.upload.dir}") String uploadDir) {
        this.documentRepository = documentRepository;
        this.knowledgeBaseRepository = knowledgeBaseRepository;
        this.eventPublisher = eventPublisher;
        this.uploadRoot = Paths.get(uploadDir).toAbsolutePath().normalize();
    }

    /** 入库结果：只暴露调用方需要的字段，避免 web 层依赖 JPA 实体。duplicate=true 表示命中同库已有文档。 */
    public record StoreResult(Long documentId, String fileName, DocumentStatus status, boolean duplicate) {
    }

    @Transactional
    public StoreResult store(Long kbId, Long userId, MultipartFile file) {
        if (!knowledgeBaseRepository.existsByIdAndUserId(kbId, userId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "资源不存在");
        }
        if (file == null || file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "文件为空，无法上传");
        }
        if (file.getSize() > MAX_FILE_SIZE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "文件超过 20MB 上限");
        }

        String originalName = extractFileName(file.getOriginalFilename());
        if (originalName.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "文件名无效");
        }
        if (originalName.length() > MAX_FILE_NAME_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "文件名过长（上限 255 字符）");
        }

        String extension = StringUtils.getFilenameExtension(originalName);
        extension = extension == null ? "" : extension.toLowerCase(Locale.ROOT);
        if (!ALLOWED_EXTENSIONS.contains(extension)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "仅支持 pdf / docx / pptx / md / txt 格式");
        }

        String contentHash = sha256Hex(file);
        Optional<Document> existing =
                documentRepository.findByKnowledgeBaseIdAndContentHash(kbId, contentHash);
        if (existing.isPresent()) {
            Document document = existing.get();
            log.info("上传命中重复：kbId={}, file={}, hash={}, 已有 documentId={}",
                    kbId, originalName, contentHash, document.getId());
            // 上次处理失败的重复文档：借这次上传自动重试，省得用户删了重传
            if (document.getStatus() == DocumentStatus.FAILED) {
                eventPublisher.publishEvent(new DocumentUploadedEvent(document.getId()));
            }
            return new StoreResult(
                    document.getId(), document.getFileName(), document.getStatus(), true);
        }

        Path kbDir = uploadRoot.resolve(String.valueOf(kbId));
        String storedName = UUID.randomUUID() + "." + extension;
        Path target = kbDir.resolve(storedName);
        try {
            Files.createDirectories(kbDir);
            Files.copy(file.getInputStream(), target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            deleteQuietly(target);
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "文件保存失败", e);
        }

        Document document = new Document(
                kbId, originalName, kbId + "/" + storedName, contentHash, DocumentStatus.PENDING);
        try {
            Document saved = documentRepository.saveAndFlush(document);
            log.info("新建文档：kbId={}, file={}, hash={}, documentId={}",
                    kbId, originalName, contentHash, saved.getId());
            // 事务提交后由 DocumentProcessingTrigger 异步解析
            eventPublisher.publishEvent(new DocumentUploadedEvent(saved.getId()));
            return new StoreResult(saved.getId(), saved.getFileName(), saved.getStatus(), false);
        } catch (DataIntegrityViolationException e) {
            // 并发上传同一文件：唯一索引兜底，先删本次落盘的文件再返回冲突
            deleteQuietly(target);
            throw new ResponseStatusException(HttpStatus.CONFLICT, "该文件已在知识库中（并发重复上传）", e);
        } catch (RuntimeException e) {
            // 文件系统不参与数据库事务：写库失败要补偿删文件，避免留下孤儿文件
            deleteQuietly(target);
            throw e;
        }
    }

    /** 删库时清理该库的上传目录；失败只记日志，DB 记录已删才是主流程。 */
    public void deleteKnowledgeBaseFiles(Long kbId) {
        Path dir = uploadRoot.resolve(String.valueOf(kbId));
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(dir)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                }
                catch (IOException e) {
                    log.warn("删除上传文件失败: {}", path, e);
                }
            });
        }
        catch (IOException e) {
            log.warn("清理上传目录失败: {}", dir, e);
        }
    }

    private static String sha256Hex(MultipartFile file) {
        try (InputStream in = file.getInputStream()) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (IOException | NoSuchAlgorithmException e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "文件校验失败", e);
        }
    }

    /** 只取最后一段文件名，兼容 / 与 \ 分隔符（客户端可能传来 ../xxx 之类的路径）。 */
    private static String extractFileName(String originalFilename) {
        if (originalFilename == null) {
            return "";
        }
        String normalized = originalFilename.replace('\\', '/');
        int separatorIndex = normalized.lastIndexOf('/');
        return separatorIndex >= 0 ? normalized.substring(separatorIndex + 1) : normalized;
    }

    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
            // 清理失败不影响主流程的错误返回
        }
    }
}
