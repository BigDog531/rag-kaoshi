package com.kaoyan.ragqa.repository;

import com.kaoyan.ragqa.entity.Document;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/**
 * 文档 Repository：F1 阶段加 findByKnowledgeBaseId（DoD 要查"考研408 库下几篇文档"）。
 */
public interface DocumentRepository extends JpaRepository<Document, Long> {

    List<Document> findByKnowledgeBaseId(Long knowledgeBaseId);
}
