package com.kaoyan.ragqa.service;

import com.kaoyan.ragqa.entity.Document;
import com.kaoyan.ragqa.entity.enums.DocumentStatus;
import com.kaoyan.ragqa.repository.ChunkRepository;
import com.kaoyan.ragqa.repository.DocumentRepository;
import com.kaoyan.ragqa.repository.KnowledgeBaseRepository;
import com.kaoyan.ragqa.service.event.DocumentUploadedEvent;
import com.kaoyan.ragqa.web.dto.DocumentListItemResponse;
import com.kaoyan.ragqa.web.dto.DocumentStatusResponse;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 文档查询与生命周期管理：状态、列表、重解析、删除。
 * 重解析通过 AFTER_COMMIT 事件复用同一条解析链路，不复制解析逻辑。
 */
@Service
public class DocumentQueryService {

    private final DocumentRepository documentRepository;
    private final ChunkRepository chunkRepository;
    private final DocumentFileStore fileStore;
    private final ApplicationEventPublisher eventPublisher;
    private final KnowledgeBaseAccessService accessService;
    private final KnowledgeBaseIndexVersionService indexVersionService;

    public DocumentQueryService(DocumentRepository documentRepository,
                                ChunkRepository chunkRepository,
                                DocumentFileStore fileStore,
                                ApplicationEventPublisher eventPublisher,
                                KnowledgeBaseAccessService accessService,
                                KnowledgeBaseIndexVersionService indexVersionService) {
        this.documentRepository = documentRepository;
        this.chunkRepository = chunkRepository;
        this.fileStore = fileStore;
        this.eventPublisher = eventPublisher;
        this.accessService = accessService;
        this.indexVersionService = indexVersionService;
    }

    @Transactional(readOnly = true)
    public DocumentStatusResponse getStatus(Long documentId, Long userId) {
        Document document = accessService.requireOwnedDocument(documentId, userId);
        long chunkCount = chunkRepository.countByDocumentId(documentId);
        return new DocumentStatusResponse(
                document.getId(), document.getKnowledgeBaseId(), document.getFileName(),
                document.getStatus(), document.getErrorMessage(), chunkCount, document.getCreatedAt());
    }

    @Transactional(readOnly = true)
    public List<DocumentListItemResponse> list(Long knowledgeBaseId, Long userId) {
        accessService.requireOwnedKbExists(knowledgeBaseId, userId);
        List<Document> documents =
                documentRepository.findByKnowledgeBaseIdOrderByCreatedAtDesc(knowledgeBaseId);
        if (documents.isEmpty()) {
            return List.of();
        }
        Map<Long, Long> chunkCounts = chunkRepository
                .countByDocumentIds(documents.stream().map(Document::getId).toList())
                .stream()
                .collect(Collectors.toMap(
                        ChunkRepository.ChunkCountView::getDocumentId,
                        ChunkRepository.ChunkCountView::getChunkCount));
        return documents.stream()
                .map(document -> new DocumentListItemResponse(
                        document.getId(), document.getFileName(), document.getStatus(),
                        document.getErrorMessage(),
                        chunkCounts.getOrDefault(document.getId(), 0L),
                        document.getCreatedAt()))
                .toList();
    }

    /** 202 后由异步线程重新解析；仅 PARSING 状态不允许重复触发，INDEXED 会重建块与向量。 */
    @Transactional
    public void reparse(Long documentId, Long userId) {
        accessService.requireOwnedDocument(documentId, userId);
        Document document = documentRepository.findByIdForUpdate(documentId)
                .orElseThrow(() -> documentNotFound(documentId));
        if (document.getStatus() == DocumentStatus.PARSING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "文档正在解析中，请稍后再试");
        }
        eventPublisher.publishEvent(new DocumentUploadedEvent(documentId));
    }

    /** 先删库、再删文件：反序会在数据库删除失败时留下“库有记录、文件没了”的坏数据。 */
    @Transactional
    public void delete(Long documentId, Long userId) {
        accessService.requireOwnedDocument(documentId, userId);
        Document document = documentRepository.findByIdForUpdate(documentId)
                .orElseThrow(() -> documentNotFound(documentId));
        String storagePath = document.getStoragePath();
        Long knowledgeBaseId = document.getKnowledgeBaseId();
        documentRepository.delete(document);
        // 文档离开可检索集合：旧答案必须失效，否则用户会看到已删除资料的回答
        indexVersionService.bump(knowledgeBaseId);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                fileStore.deleteQuietly(storagePath);
            }
        });
    }

    private static ResponseStatusException documentNotFound(Long documentId) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "文档不存在: " + documentId);
    }
}
