package com.kaoyan.ragqa.service;

import com.kaoyan.ragqa.entity.ChatSession;
import com.kaoyan.ragqa.entity.Document;
import com.kaoyan.ragqa.entity.KnowledgeBase;
import com.kaoyan.ragqa.repository.ChatSessionRepository;
import com.kaoyan.ragqa.repository.DocumentRepository;
import com.kaoyan.ragqa.repository.KnowledgeBaseRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * 归属校验统一入口。
 * 越权一律 404（不是 403）：不向攻击者泄露“这个 id 确实存在”。
 */
@Service
public class KnowledgeBaseAccessService {

    private final KnowledgeBaseRepository knowledgeBaseRepository;
    private final DocumentRepository documentRepository;
    private final ChatSessionRepository chatSessionRepository;

    public KnowledgeBaseAccessService(KnowledgeBaseRepository knowledgeBaseRepository,
                                      DocumentRepository documentRepository,
                                      ChatSessionRepository chatSessionRepository) {
        this.knowledgeBaseRepository = knowledgeBaseRepository;
        this.documentRepository = documentRepository;
        this.chatSessionRepository = chatSessionRepository;
    }

    public KnowledgeBase requireOwnedKb(Long kbId, Long userId) {
        return knowledgeBaseRepository.findByIdAndUserId(kbId, userId)
                .orElseThrow(KnowledgeBaseAccessService::notFound);
    }

    public void requireOwnedKbExists(Long kbId, Long userId) {
        if (!knowledgeBaseRepository.existsByIdAndUserId(kbId, userId)) {
            throw notFound();
        }
    }

    public Document requireOwnedDocument(Long documentId, Long userId) {
        Document document = documentRepository.findById(documentId)
                .orElseThrow(KnowledgeBaseAccessService::notFound);
        if (document.getKnowledgeBaseId() == null) {
            throw notFound();
        }
        requireOwnedKbExists(document.getKnowledgeBaseId(), userId);
        return document;
    }

    public ChatSession requireOwnedSession(Long sessionId, Long userId) {
        return chatSessionRepository.findByIdAndUserId(sessionId, userId)
                .orElseThrow(KnowledgeBaseAccessService::notFound);
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "资源不存在");
    }
}
