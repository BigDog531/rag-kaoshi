package com.kaoyan.ragqa.repository;

import com.kaoyan.ragqa.entity.Document;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/**
 * 文档 Repository：findByKnowledgeBaseId 供按库查询；内容哈希查询供上传去重。
 */
public interface DocumentRepository extends JpaRepository<Document, Long> {

    List<Document> findByKnowledgeBaseId(Long knowledgeBaseId);

    Optional<Document> findByKnowledgeBaseIdAndContentHash(Long knowledgeBaseId, String contentHash);
}
