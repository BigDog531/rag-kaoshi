package com.kaoyan.ragqa.service;

import com.kaoyan.ragqa.entity.Chunk;
import com.kaoyan.ragqa.entity.Document;
import com.kaoyan.ragqa.entity.enums.DocumentStatus;
import com.kaoyan.ragqa.repository.ChunkRepository;
import com.kaoyan.ragqa.repository.DocumentRepository;
import com.kaoyan.ragqa.service.chunk.TextChunk;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 文档状态流转：每个方法独立事务。
 * PARSING 必须单独提交，否则前端轮询看不到“解析中”；写块与状态更新放在同一事务，避免半成品。
 */
@Service
public class DocumentStatusService {

    private static final int MAX_ERROR_LENGTH = 1000;

    private final DocumentRepository documentRepository;
    private final ChunkRepository chunkRepository;
    private final KnowledgeBaseIndexVersionService indexVersionService;

    public DocumentStatusService(DocumentRepository documentRepository,
                                 ChunkRepository chunkRepository,
                                 KnowledgeBaseIndexVersionService indexVersionService) {
        this.documentRepository = documentRepository;
        this.chunkRepository = chunkRepository;
        this.indexVersionService = indexVersionService;
    }

    /** 行锁 + 状态守卫：同一文档只允许一个线程进入解析；返回 false 表示应直接退出。 */
    @Transactional
    public boolean claimForParsing(Long documentId) {
        Optional<Document> found = documentRepository.findByIdForUpdate(documentId);
        if (found.isEmpty() || !found.get().getStatus().isParsable()) {
            return false;
        }
        Document document = found.get();
        document.setStatus(DocumentStatus.PARSING);
        document.setErrorMessage(null);
        documentRepository.saveAndFlush(document);
        // 文档从此刻起随时会以新内容进入检索集合，先让旧问答缓存失效
        indexVersionService.bump(document.getKnowledgeBaseId());
        return true;
    }

    @Transactional
    public void markFailed(Long documentId, String reason) {
        documentRepository.findByIdForUpdate(documentId).ifPresent(document -> {
            DocumentStatus status = document.getStatus();
            // 只允许未结束的文档转 FAILED：INDEXED 的成功结果与既有 FAILED 不被迟到异常覆盖。
            // PENDING 必须保留：队列满时会在认领前直接把文档置失败。
            if (status != DocumentStatus.PENDING
                    && status != DocumentStatus.PARSING
                    && status != DocumentStatus.CHUNKED) {
                return;
            }
            document.setStatus(DocumentStatus.FAILED);
            document.setErrorMessage(truncate(reason));
            documentRepository.saveAndFlush(document);
            indexVersionService.bump(document.getKnowledgeBaseId());
        });
    }

    /** 删旧块 → 插新块 → 置 CHUNKED，一个事务完成；文档已删除或不在 PARSING 时直接跳过。 */
    @Transactional
    public void replaceWithChunks(Long documentId, Long knowledgeBaseId, List<TextChunk> chunks) {
        Optional<Document> found = documentRepository.findByIdForUpdate(documentId);
        // 只允许正在解析的文档重建块，避免迟到的线程覆盖另一轮处理结果
        if (found.isEmpty() || found.get().getStatus() != DocumentStatus.PARSING) {
            return;
        }
        chunkRepository.deleteByDocumentId(documentId);
        List<Chunk> entities = new ArrayList<>(chunks.size());
        for (int index = 0; index < chunks.size(); index++) {
            entities.add(new Chunk(documentId, knowledgeBaseId, index, chunks.get(index).toRawText()));
        }
        chunkRepository.saveAllAndFlush(entities);

        Document document = found.get();
        document.setStatus(DocumentStatus.CHUNKED);
        document.setErrorMessage(null);
        documentRepository.saveAndFlush(document);
    }

    /** 向量全部写入后置 INDEXED；只接受 CHUNKED → INDEXED，避免迟到结果覆盖 FAILED/PARSING/INDEXED。 */
    @Transactional
    public boolean markIndexed(Long documentId) {
        Optional<Document> found = documentRepository.findByIdForUpdate(documentId);
        if (found.isEmpty() || found.get().getStatus() != DocumentStatus.CHUNKED) {
            return false;
        }
        Document document = found.get();
        document.setStatus(DocumentStatus.INDEXED);
        document.setErrorMessage(null);
        documentRepository.saveAndFlush(document);
        // 新内容从这一刻起真正可被检索，必须让旧缓存失效
        indexVersionService.bump(document.getKnowledgeBaseId());
        return true;
    }

    private static String truncate(String reason) {
        if (reason == null || reason.isBlank()) {
            return "解析失败，请稍后重试";
        }
        return reason.length() <= MAX_ERROR_LENGTH ? reason : reason.substring(0, MAX_ERROR_LENGTH);
    }

    /** 启动恢复：把上次进程退出时残留的 PARSING 统一改成 FAILED，并写明原因。 */
    @Transactional
    public int failInterruptedParsing(String reason) {
        return documentRepository.markParsingAsFailed(
                DocumentStatus.PARSING, DocumentStatus.FAILED, truncate(reason));
    }
}
