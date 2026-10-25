package com.kaoyan.ragqa.repository;

import com.kaoyan.ragqa.entity.Document;
import com.kaoyan.ragqa.entity.KnowledgeBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 集成测试：验证 DoD"能用 SQL 查到考研408 库下几篇文档"。
 * F1 阶段预期为 0（还没传文档），SQL 能跑通即达成。
 */
@SpringBootTest
class DocumentRepositoryTest {

    @Autowired
    private DocumentRepository repo;

    @Autowired
    private KnowledgeBaseRepository kbRepo;

    @Test
    void noDocumentsYet() {
        KnowledgeBase kb = kbRepo.findByName("考研408").orElseThrow();
        List<Document> docs = repo.findByKnowledgeBaseId(kb.getId());
        assertThat(docs).isEmpty();   // DoD：能查到"考研408 库下几篇文档"，F1 阶段为 0
    }
}
