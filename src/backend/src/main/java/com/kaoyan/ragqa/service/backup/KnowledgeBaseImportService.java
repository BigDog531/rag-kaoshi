package com.kaoyan.ragqa.service.backup;

import com.kaoyan.ragqa.config.BackupProperties;
import com.kaoyan.ragqa.repository.KnowledgeBaseRepository;
import com.kaoyan.ragqa.service.DocumentStorageService;
import com.kaoyan.ragqa.web.dto.KnowledgeBaseImportResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;

/**
 * 整库导入：校验 zip 结构、清单与逐个文件的 SHA-256，然后走现有上传链路重新落盘。
 * 单份文件失败只计入报告，不阻断后面的文件；判重与自动重试沿用 DocumentStorageService 的语义。
 */
@Service
public class KnowledgeBaseImportService {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeBaseImportService.class);
    private static final int BUFFER_SIZE = 8192;
    private static final long MAX_MANIFEST_BYTES = 1024 * 1024;
    private static final int MAX_FAILURES = 20;
    private static final Pattern SHA256_PATTERN = Pattern.compile("[0-9a-fA-F]{64}");
    private static final Pattern DRIVE_PATTERN = Pattern.compile("^[A-Za-z]:.*");

    private final KnowledgeBaseRepository knowledgeBaseRepository;
    private final DocumentStorageService documentStorageService;
    private final BackupProperties properties;
    private final BackupProcessingProfile processingProfile;
    private final ObjectMapper objectMapper;

    public KnowledgeBaseImportService(KnowledgeBaseRepository knowledgeBaseRepository,
                                      DocumentStorageService documentStorageService,
                                      BackupProperties properties,
                                      BackupProcessingProfile processingProfile,
                                      ObjectMapper objectMapper) {
        this.knowledgeBaseRepository = knowledgeBaseRepository;
        this.documentStorageService = documentStorageService;
        this.properties = properties;
        this.processingProfile = processingProfile;
        this.objectMapper = objectMapper;
    }

    public KnowledgeBaseImportResponse importZip(Long kbId, Long userId, MultipartFile zipFile) {
        if (!knowledgeBaseRepository.existsByIdAndUserId(kbId, userId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "资源不存在");
        }
        if (zipFile == null || zipFile.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "备份包为空");
        }
        long maxPackageBytes = properties.maxPackageMb() * 1024L * 1024L;
        if (zipFile.getSize() > maxPackageBytes) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "备份包超过 " + properties.maxPackageMb() + "MB 上限，请拆分压缩包后重试");
        }

        Path temp = null;
        try {
            temp = Files.createTempFile("kb-import-", ".zip");
            try (InputStream in = zipFile.getInputStream()) {
                Files.copy(in, temp, StandardCopyOption.REPLACE_EXISTING);
            }
            try (ZipFile zip = new ZipFile(temp.toFile(), StandardCharsets.UTF_8)) {
                validateEntries(zip);
                BackupManifest manifest = readManifest(zip);
                validateProcessing(manifest);
                return importDocuments(kbId, userId, zip, manifest);
            }
        }
        catch (ZipException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "备份包不是有效的 zip 文件");
        }
        catch (IOException e) {
            log.warn("读取备份包失败: kbId={}", kbId, e);
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "读取备份包失败");
        }
        finally {
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                }
                catch (IOException e) {
                    log.warn("删除导入临时文件失败: {}", temp, e);
                }
            }
        }
    }

    /** zip slip 防护：绝不拿条目名拼落盘路径；这里只要发现非法条目就整包拒绝。 */
    private void validateEntries(ZipFile zip) {
        int count = 0;
        Enumeration<? extends ZipEntry> entries = zip.entries();
        while (entries.hasMoreElements()) {
            ZipEntry entry = entries.nextElement();
            count++;
            if (count > properties.maxFiles()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "备份包文件数超过上限（" + properties.maxFiles() + "）");
            }
            validateEntryName(entry.getName());
        }
    }

    private static void validateEntryName(String name) {
        if (name == null || name.indexOf('\0') >= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "压缩包包含非法路径");
        }
        String normalized = name.replace('\\', '/');
        boolean invalid = normalized.startsWith("/") || DRIVE_PATTERN.matcher(normalized).matches();
        for (String segment : normalized.split("/")) {
            if ("..".equals(segment)) {
                invalid = true;
                break;
            }
        }
        if (invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "压缩包包含非法路径：" + name);
        }
    }

    private BackupManifest readManifest(ZipFile zip) throws IOException {
        ZipEntry entry = zip.getEntry(BackupManifest.MANIFEST_ENTRY);
        if (entry == null || entry.isDirectory()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "备份包缺少 manifest.json");
        }
        byte[] bytes = readLimited(zip, entry, MAX_MANIFEST_BYTES, "manifest.json 过大");
        BackupManifest manifest;
        try {
            manifest = objectMapper.readValue(bytes, BackupManifest.class);
        }
        catch (JacksonException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "manifest.json 格式错误");
        }
        if (manifest == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "manifest.json 格式错误");
        }
        if (!BackupManifest.FORMAT.equals(manifest.format())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "备份包格式不受支持");
        }
        if (manifest.version() != BackupManifest.VERSION) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "备份包版本不受支持: " + manifest.version());
        }
        if (manifest.documents() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "manifest.json 缺少 documents");
        }
        for (BackupManifest.DocumentEntry document : manifest.documents()) {
            if (document == null
                    || !StringUtils.hasText(document.fileName())
                    || !StringUtils.hasText(document.entry())
                    || !document.entry().startsWith(BackupManifest.FILES_PREFIX)
                    || document.sha256() == null
                    || !SHA256_PATTERN.matcher(document.sha256()).matches()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "manifest.json 中的文件记录不合法");
            }
        }
        return manifest;
    }

    /**
     * 分块 / Embedding 参数不一致时拒绝导入：资料本身能落盘，但重建出的分块与向量
     * 会与导出时不同，等于给出一个"看起来成功、实际不一致"的恢复结果。
     * 旧版本包没有 processing 字段，按旧语义放行并记日志。
     */
    private void validateProcessing(BackupManifest manifest) {
        BackupManifest.ProcessingInfo packaged = manifest.processing();
        if (packaged == null) {
            log.warn("备份包未记录分块/Embedding 参数（旧格式），按当前配置重建");
            return;
        }
        BackupManifest.ProcessingInfo current = processingProfile.current();
        if (packaged.chunking() != null && !packaged.chunking().equals(current.chunking())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "备份包分块参数（" + describe(packaged.chunking())
                            + "）与当前配置（" + describe(current.chunking())
                            + "）不一致，恢复结果会不同；请改用相同参数的环境导入");
        }
        if (packaged.embedding() != null && !packaged.embedding().equals(current.embedding())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "备份包 Embedding 配置（" + describe(packaged.embedding())
                            + "）与当前配置（" + describe(current.embedding())
                            + "）不一致，恢复结果会不同；请改用相同参数的环境导入");
        }
    }

    private static String describe(BackupManifest.Chunking chunking) {
        return "maxChars=" + chunking.maxChars()
                + ", overlapChars=" + chunking.overlapChars()
                + ", minChars=" + chunking.minChars();
    }

    private static String describe(BackupManifest.EmbeddingInfo embedding) {
        return "provider=" + embedding.provider()
                + ", model=" + embedding.model()
                + ", dimension=" + embedding.dimension();
    }

    private KnowledgeBaseImportResponse importDocuments(Long kbId, Long userId, ZipFile zip,
                                                        BackupManifest manifest) {
        long maxFileBytes = properties.maxFileMb() * 1024L * 1024L;
        int imported = 0;
        int skipped = 0;
        int failed = 0;
        List<KnowledgeBaseImportResponse.ImportFailure> failures = new ArrayList<>();

        for (BackupManifest.DocumentEntry document : manifest.documents()) {
            try {
                ZipEntry entry = zip.getEntry(document.entry());
                if (entry == null || entry.isDirectory()) {
                    throw new ImportFileException("压缩包缺少文件");
                }
                byte[] bytes = readEntryBytes(zip, entry, maxFileBytes);
                if (document.size() >= 0 && document.size() != bytes.length) {
                    throw new ImportFileException("文件大小与清单不一致");
                }
                String actualHash = HexFormat.of().formatHex(sha256(bytes));
                if (!actualHash.equalsIgnoreCase(document.sha256())) {
                    throw new ImportFileException("文件校验失败（SHA-256 不一致）");
                }

                DocumentStorageService.StoreResult result = documentStorageService.store(
                        kbId, userId, new InMemoryMultipartFile(document.fileName(), bytes));
                if (result.duplicate()) {
                    skipped++;
                }
                else {
                    imported++;
                }
            }
            catch (ImportFileException e) {
                failed++;
                addFailure(failures, document.fileName(), e.getMessage());
            }
            catch (ResponseStatusException e) {
                failed++;
                addFailure(failures, document.fileName(),
                        e.getReason() == null ? "导入失败" : e.getReason());
            }
            catch (IOException e) {
                failed++;
                addFailure(failures, document.fileName(), "读取压缩包失败");
                log.warn("读取备份包条目失败: kbId={}, file={}", kbId, document.fileName(), e);
            }
            catch (RuntimeException e) {
                failed++;
                addFailure(failures, document.fileName(), "导入失败：内部错误");
                log.error("导入文档失败: kbId={}, file={}", kbId, document.fileName(), e);
            }
        }
        return new KnowledgeBaseImportResponse(imported, skipped, failed, failures);
    }

    private static byte[] readEntryBytes(ZipFile zip, ZipEntry entry, long limit) throws IOException {
        boolean tooLarge = entry.getSize() > limit;
        if (tooLarge) {
            throw new ImportFileException("文件超过 " + (limit / 1024 / 1024) + "MB 上限");
        }
        try (InputStream in = zip.getInputStream(entry)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[BUFFER_SIZE];
            long total = 0;
            int read;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > limit) {
                    throw new ImportFileException("文件超过 " + (limit / 1024 / 1024) + "MB 上限");
                }
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        }
    }

    private static byte[] readLimited(ZipFile zip, ZipEntry entry, long limit, String message)
            throws IOException {
        if (entry.getSize() > limit) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
        }
        try (InputStream in = zip.getInputStream(entry)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[BUFFER_SIZE];
            long total = 0;
            int read;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > limit) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
                }
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        }
    }

    private static byte[] sha256(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        }
        catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("当前 JVM 不支持 SHA-256", e);
        }
    }

    private static void addFailure(List<KnowledgeBaseImportResponse.ImportFailure> failures,
                                   String fileName, String reason) {
        if (failures.size() < MAX_FAILURES) {
            failures.add(new KnowledgeBaseImportResponse.ImportFailure(fileName, reason));
        }
    }

    /** 单份文件的问题：不计入整包 400，只写进导入报告。 */
    private static final class ImportFileException extends RuntimeException {
        ImportFileException(String message) {
            super(message);
        }
    }

    /** 把 zip 条目字节包装成 MultipartFile，复用 DocumentStorageService 的校验、去重与落盘。 */
    private static final class InMemoryMultipartFile implements MultipartFile {

        private final String fileName;
        private final byte[] content;

        InMemoryMultipartFile(String fileName, byte[] content) {
            this.fileName = fileName;
            this.content = content;
        }

        @Override
        public String getName() {
            return "file";
        }

        @Override
        public String getOriginalFilename() {
            return fileName;
        }

        @Override
        public String getContentType() {
            return "application/octet-stream";
        }

        @Override
        public boolean isEmpty() {
            return content.length == 0;
        }

        @Override
        public long getSize() {
            return content.length;
        }

        @Override
        public byte[] getBytes() {
            return content;
        }

        @Override
        public InputStream getInputStream() {
            return new ByteArrayInputStream(content);
        }

        @Override
        public void transferTo(File dest) throws IOException {
            Files.write(dest.toPath(), content);
        }
    }
}
