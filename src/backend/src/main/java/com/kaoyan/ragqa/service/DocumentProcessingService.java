package com.kaoyan.ragqa.service;

import com.kaoyan.ragqa.config.IndexingProperties;
import com.kaoyan.ragqa.config.ParseProperties;
import com.kaoyan.ragqa.entity.Document;
import com.kaoyan.ragqa.repository.DocumentRepository;
import com.kaoyan.ragqa.service.chunk.MarkdownTextSplitter;
import com.kaoyan.ragqa.service.chunk.PlainTextSplitter;
import com.kaoyan.ragqa.service.chunk.TextChunk;
import com.kaoyan.ragqa.service.parse.DocumentParseException;
import com.kaoyan.ragqa.service.parse.DocumentParser;
import com.kaoyan.ragqa.service.parse.DocumentType;
import com.kaoyan.ragqa.service.parse.ParsedDocument;
import com.kaoyan.ragqa.service.retrieval.RetrievalAuditScheduler;
import com.kaoyan.ragqa.service.retrieval.VectorIndexingService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * 解析流程编排：认领状态 → 解析文件 → 分块 → 落库。
 * 本类不标 @Transactional：状态变更与写块各自走 DocumentStatusService 的独立事务，
 * 保证 PARSING 能立刻被前端轮询看到，也保证失败不会把已提交的状态回滚掉。
 */
@Service
public class DocumentProcessingService {

    private static final Logger log = LoggerFactory.getLogger(DocumentProcessingService.class);

    private final DocumentRepository documentRepository;
    private final DocumentStatusService statusService;
    private final DocumentFileStore fileStore;
    private final List<DocumentParser> parsers;
    private final MarkdownTextSplitter markdownSplitter;
    private final PlainTextSplitter plainTextSplitter;
    private final ParseProperties properties;
    private final VectorIndexingService vectorIndexingService;
    private final IndexingProperties indexingProperties;
    private final RetrievalAuditScheduler auditScheduler;

    public DocumentProcessingService(DocumentRepository documentRepository,
                                     DocumentStatusService statusService,
                                     DocumentFileStore fileStore,
                                     List<DocumentParser> parsers,
                                     MarkdownTextSplitter markdownSplitter,
                                     PlainTextSplitter plainTextSplitter,
                                     ParseProperties properties,
                                     VectorIndexingService vectorIndexingService,
                                     IndexingProperties indexingProperties,
                                     RetrievalAuditScheduler auditScheduler) {
        this.documentRepository = documentRepository;
        this.statusService = statusService;
        this.fileStore = fileStore;
        this.parsers = parsers;
        this.markdownSplitter = markdownSplitter;
        this.plainTextSplitter = plainTextSplitter;
        this.properties = properties;
        this.vectorIndexingService = vectorIndexingService;
        this.indexingProperties = indexingProperties;
        this.auditScheduler = auditScheduler;
    }

    public void process(Long documentId) {
        Document document = documentRepository.findById(documentId).orElse(null);
        if (document == null) {
            log.warn("文档不存在，跳过解析: documentId={}", documentId);
            return;
        }
        if (!statusService.claimForParsing(documentId)) {
            log.info("文档状态不允许解析，跳过: documentId={}", documentId);
            return;
        }
        try {
            ParsedDocument parsed = parse(document);
            List<TextChunk> chunks = split(parsed);
            validate(parsed, chunks);
            statusService.replaceWithChunks(documentId, document.getKnowledgeBaseId(), chunks);
            log.info("解析完成: documentId={}, file={}, 块数={}",
                    documentId, document.getFileName(), chunks.size());
            indexIfEnabled(documentId, document.getFileName(), document.getKnowledgeBaseId());
        } catch (DocumentParseException e) {
            fail(documentId, document.getFileName(), e.getMessage());
        } catch (RuntimeException e) {
            // 非预期异常只把堆栈留在服务端日志，前端看到可读中文
            log.error("解析发生未预期异常: documentId={}, file={}",
                    documentId, document.getFileName(), e);
            fail(documentId, document.getFileName(), "解析过程发生内部错误，请重试");
        }
    }

    /** 分块成功后自动入库；失败置 FAILED（可重解析），不让“有块无向量”被当成成功。 */
    private void indexIfEnabled(Long documentId, String fileName, Long knowledgeBaseId) {
        if (!indexingProperties.auto()) {
            return;
        }
        try {
            int indexed = vectorIndexingService.indexDocument(documentId);
            if (statusService.markIndexed(documentId)) {
                log.info("向量入库完成: documentId={}, file={}, 块数={}",
                        documentId, fileName, indexed);
                // D46：审计异步跑，失败只记日志，不影响文档状态与上传结果
                try {
                    auditScheduler.request(knowledgeBaseId);
                }
                catch (RuntimeException e) {
                    log.warn("自动审计提交失败，不影响文档入库: documentId={}, kbId={}",
                            documentId, knowledgeBaseId, e);
                }
            }
            else {
                log.info("向量入库完成但状态已变化，跳过置 INDEXED: documentId={}, file={}, 块数={}",
                        documentId, fileName, indexed);
            }
        } catch (RuntimeException e) {
            log.error("向量入库失败: documentId={}, file={}", documentId, fileName, e);
            fail(documentId, fileName, "分块完成，但向量入库失败：" + e.getMessage());
        }
    }

    private ParsedDocument parse(Document document) {
        Path file = fileStore.resolve(document.getStoragePath());
        if (!Files.isRegularFile(file)) {
            throw new DocumentParseException("源文件不存在，请重新上传");
        }
        String extension = StringUtils.getFilenameExtension(document.getFileName());
        String normalized = extension == null ? "" : extension.toLowerCase(Locale.ROOT);
        for (DocumentParser parser : parsers) {
            if (parser.supports(normalized)) {
                return parser.parse(file);
            }
        }
        throw new DocumentParseException("不支持的文件类型: " + normalized);
    }

    private List<TextChunk> split(ParsedDocument parsed) {
        return parsed.type() == DocumentType.MARKDOWN
                ? markdownSplitter.split(parsed.text())
                : plainTextSplitter.split(parsed.text());
    }

    private void validate(ParsedDocument parsed, List<TextChunk> chunks) {
        if (parsed.text().isBlank()) {
            throw new DocumentParseException("未解析到任何文本内容");
        }
        if (parsed.text().length() > properties.maxTextChars()) {
            throw new DocumentParseException("文本超过解析上限（" + properties.maxTextChars() + " 字符）");
        }
        if (chunks.isEmpty()) {
            throw new DocumentParseException("分块结果为空，无法建立索引");
        }
        if (chunks.size() > properties.maxChunks()) {
            throw new DocumentParseException("文本块数超过上限（" + properties.maxChunks() + " 块）");
        }
    }

    private void fail(Long documentId, String fileName, String reason) {
        log.warn("解析失败: documentId={}, file={}, reason={}", documentId, fileName, reason);
        statusService.markFailed(documentId, reason);
    }
}
