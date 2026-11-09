package com.kaoyan.ragqa.repository;

import com.kaoyan.ragqa.entity.Document;
import com.kaoyan.ragqa.entity.KnowledgeBase;
import com.kaoyan.ragqa.entity.enums.DocumentStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 集成测试：验证 findByKnowledgeBaseId 只返回目标知识库的文档。
 *
 * @Transactional 自动回滚；临时知识库 + 假存储路径，不落盘、不影响真实数据。
 */
@SpringBootTest
@Transactional
class DocumentRepositoryTest {

    @Autowired
    private DocumentRepository repo;

    @Autowired
    private KnowledgeBaseRepository kbRepo;

    @Test
    void findByKnowledgeBaseIdOnlyReturnsDocumentsOfThatBase() {
        KnowledgeBase cs = kbRepo.saveAndFlush(
                new KnowledgeBase(1L, "测试库-查询A-" + UUID.randomUUID(), "临时知识库"));
        KnowledgeBase finance = kbRepo.saveAndFlush(
                new KnowledgeBase(1L, "测试库-查询B-" + UUID.randomUUID(), "临时知识库"));

        Document csDoc = repo.saveAndFlush(new Document(
                cs.getId(), "408笔记.txt", cs.getId() + "/note.txt",
                "0".repeat(64), DocumentStatus.PENDING));
        repo.saveAndFlush(new Document(
                finance.getId(), "金融笔记.txt", finance.getId() + "/note.txt",
                "1".repeat(64), DocumentStatus.PENDING));

        List<Document> docs = repo.findByKnowledgeBaseId(cs.getId());
        assertThat(docs).extracting(Document::getId).containsExactly(csDoc.getId());
        assertThat(docs).allSatisfy(doc -> assertThat(doc.getKnowledgeBaseId()).isEqualTo(cs.getId()));
    }
}
