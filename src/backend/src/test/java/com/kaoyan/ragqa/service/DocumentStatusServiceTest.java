package com.kaoyan.ragqa.service;

import com.kaoyan.ragqa.entity.Document;
import com.kaoyan.ragqa.entity.KnowledgeBase;
import com.kaoyan.ragqa.entity.enums.DocumentStatus;
import com.kaoyan.ragqa.repository.DocumentRepository;
import com.kaoyan.ragqa.repository.KnowledgeBaseRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 状态流转守卫：迟到的回调不能覆盖已经确定的终态。
 * 测试事务自动回滚，不污染种子数据。
 */
@SpringBootTest
@Transactional
class DocumentStatusServiceTest {

    @Autowired
    private DocumentStatusService statusService;

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private KnowledgeBaseRepository knowledgeBaseRepository;

    @Test
    void markFailedDoesNotOverwriteIndexedDocument() {
        long documentId = createDocument(DocumentStatus.INDEXED);

        statusService.markFailed(documentId, "迟到的失败回调");

        Document document = documentRepository.findById(documentId).orElseThrow();
        assertThat(document.getStatus()).isEqualTo(DocumentStatus.INDEXED);
        assertThat(document.getErrorMessage()).isNull();
    }

    @Test
    void markIndexedDoesNotOverwriteParsingDocument() {
        long documentId = createDocument(DocumentStatus.PARSING);

        statusService.markIndexed(documentId);

        assertThat(documentRepository.findById(documentId).orElseThrow().getStatus())
                .isEqualTo(DocumentStatus.PARSING);
    }

    @Test
    void markIndexedMovesChunkedDocumentToIndexed() {
        long documentId = createDocument(DocumentStatus.CHUNKED);

        statusService.markIndexed(documentId);

        assertThat(documentRepository.findById(documentId).orElseThrow().getStatus())
                .isEqualTo(DocumentStatus.INDEXED);
    }

    @Test
    void markFailedStillWorksForPendingDocument() {
        // 队列满时会在认领前直接把 PENDING 文档置失败，这条路径不能被守卫拦掉
        long documentId = createDocument(DocumentStatus.PENDING);

        statusService.markFailed(documentId, "解析队列已满，请稍后重试");

        Document document = documentRepository.findById(documentId).orElseThrow();
        assertThat(document.getStatus()).isEqualTo(DocumentStatus.FAILED);
        assertThat(document.getErrorMessage()).isEqualTo("解析队列已满，请稍后重试");
    }

    private long createDocument(DocumentStatus status) {
        KnowledgeBase kb = knowledgeBaseRepository.saveAndFlush(new KnowledgeBase(
                1L, "F5-status-" + UUID.randomUUID(), "F5 状态守卫测试临时库"));
        return documentRepository.saveAndFlush(new Document(
                kb.getId(), "status.md", "/tmp/status.md",
                UUID.randomUUID().toString().replace("-", ""), status))
                .getId();
    }
}
